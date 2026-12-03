# OpenPnP Modern UI (Phase 1)

This folder contains the first Vue 3 + TypeScript UI shell for the gradual OpenPnP interface modernization.

## Scope in this phase

- Establishes the approved light industrial desktop visual language.
- Places the **Machine Workspace** and **Configuration Panel** as peer panels.
- The Machine Workspace contains a camera preview placeholder, machine status, jog-control layout, homing and emergency-stop affordances.
- The Configuration Panel keeps its own left navigation and right editor area.
- Preserves the agreed configuration order:
  1. Machine Structure
  2. Mainboard & Firmware
  3. Motion Axes
  4. Coordinates & Positions
  5. Cameras & Calibration
  6. Peripheral Devices
  7. Validation & Release

## Safety and integration status

This is a UI shell only. It does not connect to hardware, camera streams, serial ports, or machine motion APIs. Motion buttons are deliberately disabled until a local Java adapter exposes validated machine state, interlocks, limits, and explicit motion commands. The Java/OpenPnP core remains the authority for machine control and emergency-stop behavior.

## Run locally

Requires Node.js 20 or later.

```bash
cd ui
npm install
npm run dev
```

Build and type-check:

```bash
npm run build
```

## Next integration steps

1. Audit the existing OpenPnP camera, machine, axis, head, nozzle, and motion APIs.
2. Define typed local HTTP/WebSocket contracts in a separate adapter layer.
3. Implement read-only machine/camera status first.
4. Add guarded motion commands only after server-side interlocks and safety tests exist.
5. Migrate configuration screens incrementally while retaining the existing Java core and XML compatibility.
