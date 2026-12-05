export interface AxisStatus { id: string; name: string; type: 'X' | 'Y' | 'Z' | 'Rotation' | null }
export interface HeadStatus { id: string; name: string; nozzleCount: number }
export interface DriverStatus { id: string; name: string }
export interface MachineStatus {
  available: boolean; enabled?: boolean; homed?: boolean; busy?: boolean
  axes?: AxisStatus[]; heads?: HeadStatus[]; drivers?: DriverStatus[]
}
export interface CameraInfo { id: string; name: string; looking: 'Up' | 'Down' | null; width: number; height: number }
export interface CameraDevice { id: string; name: string; source: 'openpnp' | 'webcam' }
export interface LengthValue { value: number; units: string | null }
export interface AxisConfig {
  id: string; name: string; type: string | null
  controller: boolean
  driverId?: string | null; driverName?: string | null
  letter?: string; units?: string | null
  homeCoordinate?: LengthValue | null
  invertLinearRotational?: boolean
  limitRotation?: boolean; wrapAroundRotation?: boolean
  preMoveCommand?: string | null
  resolution?: number; stepsPerUnit?: number
  softLimitLow?: LengthValue | null; softLimitLowEnabled?: boolean
  softLimitHigh?: LengthValue | null; softLimitHighEnabled?: boolean
  safeZoneLow?: LengthValue | null; safeZoneLowEnabled?: boolean
  safeZoneHigh?: LengthValue | null; safeZoneHighEnabled?: boolean
  feedratePerSecond?: LengthValue | null
  accelerationPerSecond2?: LengthValue | null
  jerkPerSecond3?: LengthValue | null
}
const API_BASE = import.meta.env.VITE_OPENPNP_API_BASE ?? 'http://127.0.0.1:4174/api/v1'
async function getJson<T>(path: string): Promise<T> {
  const response = await fetch(`${API_BASE}${path}`, { cache: 'no-store' })
  if (!response.ok) throw new Error(`OpenPnP API returned HTTP ${response.status}`)
  return response.json() as Promise<T>
}
export const openPnpApi = {
  status: () => getJson<MachineStatus>('/status'),
  cameras: () => getJson<CameraInfo[]>('/cameras'),
  cameraDevices: () => getJson<CameraDevice[]>('/camera-devices'),
  axes: () => getJson<AxisConfig[]>('/axes'),
  frameUrl: (cameraId: string) => `${API_BASE}/cameras/${encodeURIComponent(cameraId)}/frame.jpg`,
  deviceFrameUrl: (deviceId: string) => `${API_BASE}/camera-devices/${encodeURIComponent(deviceId)}/frame.jpg`,
  legacyFrameUrl: (moduleId: string) => `${API_BASE}/legacy/${encodeURIComponent(moduleId)}/frame.png`,
  applyConfig: async (machineXml: string, configTxt: string) => {
    const response = await fetch(`${API_BASE}/config/apply`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ machineXml, configTxt })
    })
    if (!response.ok) throw new Error(`写入 OpenPnP 配置失败（HTTP ${response.status}）`)
    return response.json() as Promise<{ applied: boolean; directory: string; files: string[] }>
  },
  testOutput: async (command: string) => {
    const response = await fetch(`${API_BASE}/test-output`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ command })
    })
    if (!response.ok) {
      let message = `测试引脚指令发送失败（HTTP ${response.status}）`
      try {
        const body = await response.json() as { message?: string }
        if (body?.message) message = body.message
      }
      catch { /* 保留默认提示 */ }
      throw new Error(message)
    }
    return response.json() as Promise<{ sent: boolean; command: string }>
  },
  openLegacyModule: async (moduleId: string) => {
    const response = await fetch(`${API_BASE}/ui/open/${encodeURIComponent(moduleId)}`, { method: 'POST' })
    if (!response.ok) throw new Error(`无法打开原版模块（HTTP ${response.status}）`)
    return response.json() as Promise<{ opened: boolean; module: string }>
  }
}
