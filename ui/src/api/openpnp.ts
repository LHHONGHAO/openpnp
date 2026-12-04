export interface AxisStatus { id: string; name: string; type: 'X' | 'Y' | 'Z' | 'Rotation' | null }
export interface HeadStatus { id: string; name: string; nozzleCount: number }
export interface DriverStatus { id: string; name: string }
export interface MachineStatus {
  available: boolean; enabled?: boolean; homed?: boolean; busy?: boolean
  axes?: AxisStatus[]; heads?: HeadStatus[]; drivers?: DriverStatus[]
}
export interface CameraInfo { id: string; name: string; looking: 'Up' | 'Down' | null; width: number; height: number }
const API_BASE = import.meta.env.VITE_OPENPNP_API_BASE ?? 'http://127.0.0.1:4174/api/v1'
async function getJson<T>(path: string): Promise<T> {
  const response = await fetch(`${API_BASE}${path}`, { cache: 'no-store' })
  if (!response.ok) throw new Error(`OpenPnP API returned HTTP ${response.status}`)
  return response.json() as Promise<T>
}
export const openPnpApi = {
  status: () => getJson<MachineStatus>('/status'),
  cameras: () => getJson<CameraInfo[]>('/cameras'),
  frameUrl: (cameraId: string) => `${API_BASE}/cameras/${encodeURIComponent(cameraId)}/frame.jpg`,
  legacyFrameUrl: (moduleId: string) => `${API_BASE}/legacy/${encodeURIComponent(moduleId)}/frame.png`,
  openLegacyModule: async (moduleId: string) => {
    const response = await fetch(`${API_BASE}/ui/open/${encodeURIComponent(moduleId)}`, { method: 'POST' })
    if (!response.ok) throw new Error(`无法打开原版模块（HTTP ${response.status}）`)
    return response.json() as Promise<{ opened: boolean; module: string }>
  }
}
