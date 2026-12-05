/*
 * Copyright (C) 2026 OpenPnP contributors
 * Licensed under the GNU General Public License version 3 or later.
 */
package org.openpnp.api;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.openpnp.machine.reference.axis.ReferenceControllerAxis;
import org.openpnp.machine.reference.driver.GcodeDriver;
import org.openpnp.model.Configuration;
import org.openpnp.model.Length;
import org.openpnp.spi.Axis;
import org.openpnp.spi.Camera;
import org.openpnp.spi.ControllerAxis;
import org.openpnp.spi.Driver;
import org.openpnp.spi.Head;
import org.openpnp.spi.Machine;

/** Loopback-only bridge for read-only machine data and explicit legacy UI navigation. */
public final class LocalApiServer {
    public static final int DEFAULT_PORT = 4174;
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    private static volatile HttpServer server;
    private static volatile Configuration configuration;
    private static volatile Consumer<String> legacyModuleOpener;
    private static volatile LegacyModuleRenderer legacyModuleRenderer;
    private LocalApiServer() { }

    /** Renders an original Swing module panel for the read-only workbench mirror. */
    public interface LegacyModuleRenderer {
        BufferedImage render(String moduleId) throws Exception;
    }

    public static synchronized void start(Configuration configuration, Consumer<String> opener,
            LegacyModuleRenderer renderer) throws IOException {
        LocalApiServer.configuration = configuration;
        legacyModuleOpener = opener;
        legacyModuleRenderer = renderer;
        if (server != null) return;
        HttpServer candidate = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), DEFAULT_PORT), 0);
        candidate.createContext("/api/v1/status", exchange -> handleJson(exchange, () -> status(configuration.getMachine())));
        candidate.createContext("/api/v1/cameras", exchange -> handleJson(exchange, () -> cameras(configuration.getMachine())));
        candidate.createContext("/api/v1/axes", exchange -> handleJson(exchange, () -> axes(configuration.getMachine())));
        candidate.createContext("/api/v1/cameras/", exchange -> handleFrame(exchange, configuration.getMachine()));
        candidate.createContext("/api/v1/camera-devices", exchange -> handleJson(exchange, LocalApiServer::cameraDevices));
        candidate.createContext("/api/v1/camera-devices/", LocalApiServer::handleDeviceFrame);
        candidate.createContext("/api/v1/config/apply", LocalApiServer::handleApplyConfig);
        candidate.createContext("/api/v1/test-output", LocalApiServer::handleTestOutput);
        candidate.createContext("/api/v1/legacy/", LocalApiServer::handleLegacyMirror);
        candidate.createContext("/api/v1/ui/open/", LocalApiServer::handleLegacyUi);
        candidate.setExecutor(Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "OpenPnP-LocalApi");
            thread.setDaemon(true);
            return thread;
        }));
        candidate.start();
        server = candidate;
        Runtime.getRuntime().addShutdownHook(new Thread(LocalApiServer::stop, "OpenPnP-LocalApi-Shutdown"));
    }

    public static synchronized void stop() {
        if (server != null) { server.stop(1); server = null; }
        legacyModuleOpener = null;
        legacyModuleRenderer = null;
        synchronized (DEVICE_GRABBER_LOCK) {
            deviceGrabbers.clear();
        }
    }

    /** Serves a read-only PNG snapshot of an original Swing module panel. */
    private static void handleLegacyMirror(HttpExchange exchange) throws IOException {
        if (!prepare(exchange)) return;
        if (!"GET".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "application/json; charset=utf-8", GSON.toJson(error("method_not_allowed", "GET required")));
            return;
        }
        String prefix = "/api/v1/legacy/", suffix = "/frame.png";
        String path = exchange.getRequestURI().getPath();
        if (!path.startsWith(prefix) || !path.endsWith(suffix) || path.length() <= prefix.length() + suffix.length()) {
            send(exchange, 404, "application/json; charset=utf-8", GSON.toJson(error("not_found", "Module id required")));
            return;
        }
        String moduleId = URLDecoder.decode(path.substring(prefix.length(), path.length() - suffix.length()), "UTF-8");
        LegacyModuleRenderer renderer = legacyModuleRenderer;
        if (renderer == null) {
            send(exchange, 503, "application/json; charset=utf-8", GSON.toJson(error("legacy_ui_unavailable", "Legacy UI mirror is not ready")));
            return;
        }
        try {
            BufferedImage image = renderer.render(moduleId);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (image == null || !ImageIO.write(image, "png", output)) {
                throw new IOException("PNG encoder unavailable");
            }
            sendBytes(exchange, 200, "image/png", output.toByteArray());
        }
        catch (IllegalArgumentException e) {
            send(exchange, 404, "application/json; charset=utf-8", GSON.toJson(error("unknown_module", e.getMessage())));
        }
        catch (Exception e) {
            send(exchange, 503, "application/json; charset=utf-8", GSON.toJson(error("legacy_mirror_failed", e.getMessage())));
        }
    }


    private static void handleLegacyUi(HttpExchange exchange) throws IOException {
        if (!prepare(exchange)) return;
        if (!"POST".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "application/json; charset=utf-8", GSON.toJson(error("method_not_allowed", "POST required")));
            return;
        }
        String prefix = "/api/v1/ui/open/";
        String path = exchange.getRequestURI().getPath();
        if (!path.startsWith(prefix) || path.length() <= prefix.length()) {
            send(exchange, 404, "application/json; charset=utf-8", GSON.toJson(error("not_found", "Module id required")));
            return;
        }
        String moduleId = URLDecoder.decode(path.substring(prefix.length()), "UTF-8");
        Consumer<String> opener = legacyModuleOpener;
        if (opener == null) {
            send(exchange, 503, "application/json; charset=utf-8", GSON.toJson(error("legacy_ui_unavailable", "Legacy UI bridge is not ready")));
            return;
        }
        try {
            opener.accept(moduleId);
            Map<String, Object> result = new LinkedHashMap<String, Object>();
            result.put("opened", true);
            result.put("module", moduleId);
            send(exchange, 200, "application/json; charset=utf-8", GSON.toJson(result));
        } catch (IllegalArgumentException e) {
            send(exchange, 404, "application/json; charset=utf-8", GSON.toJson(error("unknown_module", e.getMessage())));
        } catch (Exception e) {
            send(exchange, 503, "application/json; charset=utf-8", GSON.toJson(error("legacy_ui_failed", e.getMessage())));
        }
    }

    /** Writes the generated machine.xml and mainboard config.txt into the OpenPnP configuration directory. */
    private static void handleApplyConfig(HttpExchange exchange) throws IOException {
        if (!prepare(exchange)) return;
        if (!"POST".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "application/json; charset=utf-8", GSON.toJson(error("method_not_allowed", "POST required")));
            return;
        }
        Configuration config = configuration;
        if (config == null) {
            send(exchange, 503, "application/json; charset=utf-8", GSON.toJson(error("configuration_unavailable", "OpenPnP configuration is not ready")));
            return;
        }
        try {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<?, ?> payload = GSON.fromJson(body, Map.class);
            String machineXml = payload == null || payload.get("machineXml") == null ? "" : payload.get("machineXml").toString();
            String configTxt = payload == null || payload.get("configTxt") == null ? "" : payload.get("configTxt").toString();
            if (!machineXml.contains("<openpnp-machine")) {
                send(exchange, 400, "application/json; charset=utf-8",
                        GSON.toJson(error("invalid_machine_xml", "machineXml must contain an openpnp-machine root element")));
                return;
            }
            File directory = config.getConfigurationDirectory();
            Files.createDirectories(directory.toPath());
            Path machinePath = new File(directory, "machine.xml").toPath();
            Path configPath = new File(directory, "config.txt").toPath();
            if (Files.exists(machinePath)) {
                Files.copy(machinePath, new File(directory, "machine.xml.bak").toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.write(machinePath, machineXml.getBytes(StandardCharsets.UTF_8));
            Files.write(configPath, configTxt.getBytes(StandardCharsets.UTF_8));
            Map<String, Object> result = new LinkedHashMap<String, Object>();
            result.put("applied", true);
            result.put("directory", directory.getAbsolutePath());
            List<String> files = new ArrayList<String>();
            files.add(machinePath.toString());
            files.add(configPath.toString());
            result.put("files", files);
            send(exchange, 200, "application/json; charset=utf-8", GSON.toJson(result));
        }
        catch (Exception e) {
            send(exchange, 500, "application/json; charset=utf-8", GSON.toJson(error("apply_failed", e.getMessage())));
        }
    }

    /** Sends one whitelisted output test command (M800-M811) through the machine's G-code driver. */
    private static void handleTestOutput(HttpExchange exchange) throws IOException {
        if (!prepare(exchange)) return;
        if (!"POST".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "application/json; charset=utf-8", GSON.toJson(error("method_not_allowed", "POST required")));
            return;
        }
        Configuration config = configuration;
        Machine machine = config == null ? null : config.getMachine();
        if (machine == null) {
            send(exchange, 503, "application/json; charset=utf-8", GSON.toJson(error("machine_unavailable", "OpenPnP machine is not ready")));
            return;
        }
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<?, ?> payload = GSON.fromJson(body, Map.class);
        String command = payload == null || payload.get("command") == null ? "" : payload.get("command").toString().trim();
        if (!command.matches("M8(0[0-9]|1[01])")) {
            send(exchange, 400, "application/json; charset=utf-8",
                    GSON.toJson(error("invalid_command", "command must be one of M800-M811")));
            return;
        }
        if (!machine.isEnabled()) {
            send(exchange, 409, "application/json; charset=utf-8",
                    GSON.toJson(error("machine_not_enabled", "机器未使能，请先在 OpenPnP 中连接并启用机器")));
            return;
        }
        GcodeDriver driver = null;
        for (Driver candidate : machine.getDrivers()) {
            if (candidate instanceof GcodeDriver) {
                driver = (GcodeDriver) candidate;
                break;
            }
        }
        if (driver == null) {
            send(exchange, 503, "application/json; charset=utf-8",
                    GSON.toJson(error("driver_unavailable", "未找到 GcodeDriver")));
            return;
        }
        try {
            driver.sendCommand(command, 3000);
            Map<String, Object> result = new LinkedHashMap<String, Object>();
            result.put("sent", true);
            result.put("command", command);
            send(exchange, 200, "application/json; charset=utf-8", GSON.toJson(result));
        }
        catch (Exception e) {
            send(exchange, 503, "application/json; charset=utf-8", GSON.toJson(error("command_failed", e.getMessage())));
        }
    }

    private interface Supplier { Object get() throws Exception; }

    private static void handleJson(HttpExchange exchange, Supplier supplier) throws IOException {
        if (!prepare(exchange)) return;
        if (!"GET".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "application/json; charset=utf-8", "{\"error\":\"method_not_allowed\"}");
            return;
        }
        try {
            send(exchange, 200, "application/json; charset=utf-8", GSON.toJson(supplier.get()));
        } catch (Exception e) {
            send(exchange, 503, "application/json; charset=utf-8", GSON.toJson(error("machine_unavailable", e.getMessage())));
        }
    }

    private static Map<String, Object> status(Machine machine) {
        Map<String, Object> result = new LinkedHashMap<String, Object>();
        result.put("available", machine != null);
        if (machine == null) return result;
        result.put("enabled", machine.isEnabled());
        result.put("homed", machine.isHomed());
        result.put("busy", machine.isBusy());
        List<Map<String, Object>> axes = new ArrayList<Map<String, Object>>();
        for (Axis axis : machine.getAxes()) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("id", axis.getId()); item.put("name", axis.getName());
            item.put("type", axis.getType() == null ? null : axis.getType().name()); axes.add(item);
        }
        result.put("axes", axes);
        List<Map<String, Object>> heads = new ArrayList<Map<String, Object>>();
        for (Head head : machine.getHeads()) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("id", head.getId()); item.put("name", head.getName());
            item.put("nozzleCount", head.getNozzles().size()); heads.add(item);
        }
        result.put("heads", heads);
        List<Map<String, Object>> drivers = new ArrayList<Map<String, Object>>();
        for (Driver driver : machine.getDrivers()) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("id", driver.getId()); item.put("name", driver.getName()); drivers.add(item);
        }
        result.put("drivers", drivers);
        return result;
    }

    /** Detailed axis configuration mirroring the original OpenPnP axis wizard. */
    private static List<Map<String, Object>> axes(Machine machine) {
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();
        if (machine == null) return result;
        for (Axis axis : machine.getAxes()) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("id", axis.getId());
            item.put("name", axis.getName());
            item.put("type", axis.getType() == null ? null : axis.getType().name());
            item.put("controller", axis instanceof ControllerAxis);
            if (axis instanceof ControllerAxis) {
                ControllerAxis controllerAxis = (ControllerAxis) axis;
                Driver driver = controllerAxis.getDriver();
                item.put("driverId", driver == null ? null : driver.getId());
                item.put("driverName", driver == null ? null : driver.getName());
                item.put("letter", controllerAxis.getLetter());
                item.put("units", controllerAxis.getUnits() == null ? null : controllerAxis.getUnits().name());
                item.put("homeCoordinate", lengthValue(controllerAxis.getHomeCoordinate()));
            }
            if (axis instanceof ReferenceControllerAxis) {
                ReferenceControllerAxis referenceAxis = (ReferenceControllerAxis) axis;
                item.put("invertLinearRotational", referenceAxis.isInvertLinearRotational());
                item.put("limitRotation", referenceAxis.isLimitRotation());
                item.put("wrapAroundRotation", referenceAxis.isWrapAroundRotation());
                item.put("preMoveCommand", referenceAxis.getPreMoveCommand());
                item.put("resolution", referenceAxis.getResolution());
                item.put("stepsPerUnit", referenceAxis.getResolution() > 0 ? 1.0 / referenceAxis.getResolution() : 0);
                item.put("softLimitLow", lengthValue(referenceAxis.getSoftLimitLow()));
                item.put("softLimitLowEnabled", referenceAxis.isSoftLimitLowEnabled());
                item.put("softLimitHigh", lengthValue(referenceAxis.getSoftLimitHigh()));
                item.put("softLimitHighEnabled", referenceAxis.isSoftLimitHighEnabled());
                item.put("safeZoneLow", lengthValue(referenceAxis.getSafeZoneLow()));
                item.put("safeZoneLowEnabled", referenceAxis.isSafeZoneLowEnabled());
                item.put("safeZoneHigh", lengthValue(referenceAxis.getSafeZoneHigh()));
                item.put("safeZoneHighEnabled", referenceAxis.isSafeZoneHighEnabled());
                item.put("feedratePerSecond", lengthValue(referenceAxis.getFeedratePerSecond()));
                item.put("accelerationPerSecond2", lengthValue(referenceAxis.getAccelerationPerSecond2()));
                item.put("jerkPerSecond3", lengthValue(referenceAxis.getJerkPerSecond3()));
            }
            result.add(item);
        }
        return result;
    }

    private static Map<String, Object> lengthValue(Length length) {
        if (length == null) return null;
        Map<String, Object> value = new LinkedHashMap<String, Object>();
        value.put("value", length.getValue());
        value.put("units", length.getUnits() == null ? null : length.getUnits().name());
        return value;
    }

    private static List<Map<String, Object>> cameras(Machine machine) {
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();
        if (machine == null) return result;
        for (Camera camera : machine.getAllCameras()) {
            Map<String, Object> item = new LinkedHashMap<String, Object>();
            item.put("id", camera.getId()); item.put("name", camera.getName());
            item.put("looking", camera.getLooking() == null ? null : camera.getLooking().name());
            item.put("width", camera.getWidth()); item.put("height", camera.getHeight()); result.add(item);
        }
        return result;
    }

    /** Enumerates physical camera devices attached to this machine (OpenPnP capture and webcam backends). */
    private static List<Map<String, Object>> cameraDevices() {
        List<Map<String, Object>> result = new ArrayList<Map<String, Object>>();
        Set<String> seen = new HashSet<String>();
        try {
            org.openpnp.capture.OpenPnpCapture capture = new org.openpnp.capture.OpenPnpCapture();
            for (org.openpnp.capture.CaptureDevice device : capture.getDevices()) {
                String id = device.getUniqueId();
                String name = device.getName() == null ? id : device.getName();
                if (id == null || !seen.add(name.toLowerCase())) continue;
                Map<String, Object> item = new LinkedHashMap<String, Object>();
                item.put("id", id);
                item.put("name", name);
                item.put("source", "openpnp");
                result.add(item);
            }
        } catch (Throwable t) { }
        // OpenPnP capture 已列出物理设备时不再重复列出 webcam 后端的同名设备。
        if (result.isEmpty()) {
            try {
                for (com.github.sarxos.webcam.Webcam webcam : com.github.sarxos.webcam.Webcam.getWebcams()) {
                    String name = webcam.getName();
                    if (name == null || !seen.add(name.toLowerCase())) continue;
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("id", name);
                    item.put("name", name);
                    item.put("source", "webcam");
                    result.add(item);
                }
            } catch (Throwable t) { }
        }
        return result;
    }

    /** Serves a live JPEG frame from a physical camera device selected in the workbench. */
    private static void handleDeviceFrame(HttpExchange exchange) throws IOException {
        if (!prepare(exchange)) return;
        if (!"GET".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "application/json; charset=utf-8", "{\"error\":\"method_not_allowed\"}"); return;
        }
        String prefix = "/api/v1/camera-devices/", suffix = "/frame.jpg";
        String path = exchange.getRequestURI().getPath();
        if (!path.startsWith(prefix) || !path.endsWith(suffix)) {
            send(exchange, 404, "application/json; charset=utf-8", "{\"error\":\"not_found\"}"); return;
        }
        String id = URLDecoder.decode(path.substring(prefix.length(), path.length() - suffix.length()), "UTF-8");
        try {
            BufferedImage image = latestDeviceFrame(id, 2000);
            if (image == null) {
                send(exchange, 503, "application/json; charset=utf-8",
                        GSON.toJson(error("device_frame_unavailable", "Camera device is not producing frames")));
                return;
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!ImageIO.write(image, "jpg", output)) throw new IOException("JPEG encoder unavailable");
            sendBytes(exchange, 200, "image/jpeg", output.toByteArray());
        } catch (Exception e) {
            send(exchange, 503, "application/json; charset=utf-8", GSON.toJson(error("device_capture_failed", e.getMessage())));
        }
    }

    /** Keeps a background capture thread per device so native camera calls never block HTTP requests. */
    private static final class DeviceFrameGrabber implements Runnable {
        private final String id;
        private volatile BufferedImage latest;
        private volatile long latestTime;
        private volatile long lastRequested = System.currentTimeMillis();

        DeviceFrameGrabber(String id) {
            this.id = id;
            Thread thread = new Thread(this, "OpenPnP-DeviceFrame");
            thread.setDaemon(true);
            thread.start();
        }

        void touch() { lastRequested = System.currentTimeMillis(); }

        BufferedImage latestFrame() {
            BufferedImage image = latest;
            return image != null && System.currentTimeMillis() - latestTime < 5000 ? image : null;
        }

        boolean isIdle() { return System.currentTimeMillis() - lastRequested > 20000; }

        @Override
        public void run() {
            while (!isIdle()) {
                org.openpnp.capture.OpenPnpCapture capture = null;
                org.openpnp.capture.CaptureStream stream = null;
                try {
                    capture = new org.openpnp.capture.OpenPnpCapture();
                    for (org.openpnp.capture.CaptureDevice device : capture.getDevices()) {
                        if (!id.equals(device.getUniqueId())) continue;
                        List<org.openpnp.capture.CaptureFormat> formats = device.getFormats();
                        if (formats.isEmpty()) break;
                        org.openpnp.capture.CaptureFormat chosen = formats.get(0);
                        for (org.openpnp.capture.CaptureFormat format : formats) {
                            org.openpnp.capture.library.CapFormatInfo info = format.getFormatInfo();
                            if (info.width == 640 && info.height == 480) { chosen = format; break; }
                        }
                        stream = device.openStream(chosen);
                        break;
                    }
                } catch (Throwable t) { }

                if (stream == null) {
                    closeQuietly(stream, capture);
                    if (!sleepQuietly(1000)) return;
                    continue;
                }

                long lastFrame = System.currentTimeMillis();
                try {
                    while (!isIdle()) {
                        if (stream.hasNewFrame()) {
                            BufferedImage image = stream.capture();
                            if (image != null) { latest = image; latestTime = System.currentTimeMillis(); }
                            lastFrame = System.currentTimeMillis();
                        } else if (System.currentTimeMillis() - lastFrame > 3000) {
                            break; // No frames for a while: reopen the device.
                        } else {
                            Thread.sleep(10);
                        }
                    }
                } catch (Throwable t) {
                } finally {
                    closeQuietly(stream, capture);
                }
                if (!sleepQuietly(1000)) return;
            }
            synchronized (DEVICE_GRABBER_LOCK) {
                if (deviceGrabbers.get(id) == this) deviceGrabbers.remove(id);
            }
        }

        private static void closeQuietly(org.openpnp.capture.CaptureStream stream, org.openpnp.capture.OpenPnpCapture capture) {
            try { if (stream != null) stream.close(); } catch (Throwable t) { }
            try { if (capture != null) capture.close(); } catch (Throwable t) { }
        }

        private boolean sleepQuietly(long millis) {
            try { Thread.sleep(millis); } catch (InterruptedException e) { return false; }
            return true;
        }
    }

    private static final Object DEVICE_GRABBER_LOCK = new Object();
    private static final Map<String, DeviceFrameGrabber> deviceGrabbers = new LinkedHashMap<String, DeviceFrameGrabber>();

    /** Waits up to the given timeout for the background grabber to produce its first frame. */
    private static BufferedImage latestDeviceFrame(String id, long timeoutMilliseconds) {
        DeviceFrameGrabber grabber;
        synchronized (DEVICE_GRABBER_LOCK) {
            java.util.Iterator<Map.Entry<String, DeviceFrameGrabber>> iterator = deviceGrabbers.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<String, DeviceFrameGrabber> entry = iterator.next();
                if (entry.getValue().isIdle()) iterator.remove();
            }
            grabber = deviceGrabbers.get(id);
            if (grabber == null) {
                grabber = new DeviceFrameGrabber(id);
                deviceGrabbers.put(id, grabber);
            }
            grabber.touch();
        }
        long deadline = System.currentTimeMillis() + Math.max(0, timeoutMilliseconds);
        BufferedImage frame = grabber.latestFrame();
        while (frame == null && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(50);
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            grabber.touch();
            frame = grabber.latestFrame();
        }
        return frame;
    }

    private static void handleFrame(HttpExchange exchange, Machine machine) throws IOException {
        if (!prepare(exchange)) return;
        if (!"GET".equals(exchange.getRequestMethod())) {
            send(exchange, 405, "application/json; charset=utf-8", "{\"error\":\"method_not_allowed\"}"); return;
        }
        String prefix = "/api/v1/cameras/", suffix = "/frame.jpg";
        String path = exchange.getRequestURI().getPath();
        if (!path.startsWith(prefix) || !path.endsWith(suffix)) {
            send(exchange, 404, "application/json; charset=utf-8", "{\"error\":\"not_found\"}"); return;
        }
        String id = URLDecoder.decode(path.substring(prefix.length(), path.length() - suffix.length()), "UTF-8");
        Camera selected = null;
        if (machine != null) for (Camera camera : machine.getAllCameras()) if (camera.getId().equals(id)) { selected = camera; break; }
        if (selected == null) {
            send(exchange, 404, "application/json; charset=utf-8", "{\"error\":\"camera_not_found\"}"); return;
        }
        try {
            BufferedImage image = selected.capture();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!ImageIO.write(image, "jpg", output)) throw new IOException("JPEG encoder unavailable");
            sendBytes(exchange, 200, "image/jpeg", output.toByteArray());
        } catch (Exception e) {
            send(exchange, 503, "application/json; charset=utf-8", GSON.toJson(error("camera_capture_failed", e.getMessage())));
        }
    }

    private static Map<String, Object> error(String code, String message) {
        Map<String, Object> value = new LinkedHashMap<String, Object>();
        value.put("error", code); value.put("message", message); return value;
    }

    private static boolean prepare(HttpExchange exchange) throws IOException {
        String origin = exchange.getRequestHeaders().getFirst("Origin");
        if (origin != null && !("http://127.0.0.1:4173".equals(origin) || "http://localhost:4173".equals(origin)
                || "http://127.0.0.1:4174".equals(origin) || "http://localhost:4174".equals(origin))) {
            send(exchange, 403, "application/json; charset=utf-8", "{\"error\":\"origin_not_allowed\"}"); return false;
        }
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        if (origin != null) {
            exchange.getResponseHeaders().set("Access-Control-Allow-Origin", origin);
            exchange.getResponseHeaders().set("Vary", "Origin");
        }
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
        if ("OPTIONS".equals(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(204, -1); exchange.close(); return false;
        }
        return true;
    }

    private static void send(HttpExchange exchange, int status, String type, String body) throws IOException {
        sendBytes(exchange, status, type, body.getBytes(StandardCharsets.UTF_8));
    }
    private static void sendBytes(HttpExchange exchange, int status, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body); exchange.close();
    }
}
