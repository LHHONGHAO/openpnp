export type MachineTopology = 'gantry' | 'custom'

export interface MachineStructure {
  name: string
  topology: MachineTopology
  workAreaWidthMm: number
  workAreaHeightMm: number
  headCount: number
  nozzlesPerHead: number
  topCameraCount: number
  bottomCameraCount: number
}

export interface MachineStructureIssue {
  field: keyof MachineStructure
  message: string
}

export const defaultMachineStructure: MachineStructure = {
  name: '新建贴片机',
  topology: 'gantry',
  workAreaWidthMm: 300,
  workAreaHeightMm: 200,
  headCount: 1,
  nozzlesPerHead: 1,
  topCameraCount: 1,
  bottomCameraCount: 1
}

export function validateMachineStructure(
  structure: MachineStructure
): MachineStructureIssue[] {
  const issues: MachineStructureIssue[] = []
  if (!structure.name.trim()) {
    issues.push({ field: 'name', message: '请输入机器名称' })
  }
  if (!Number.isFinite(structure.workAreaWidthMm) || structure.workAreaWidthMm <= 0) {
    issues.push({ field: 'workAreaWidthMm', message: '工作区域宽度必须大于 0' })
  }
  if (!Number.isFinite(structure.workAreaHeightMm) || structure.workAreaHeightMm <= 0) {
    issues.push({ field: 'workAreaHeightMm', message: '工作区域高度必须大于 0' })
  }
  if (!Number.isInteger(structure.headCount) || structure.headCount < 1 || structure.headCount > 8) {
    issues.push({ field: 'headCount', message: '机头数量必须为 1–8 的整数' })
  }
  if (!Number.isInteger(structure.nozzlesPerHead) || structure.nozzlesPerHead < 1 || structure.nozzlesPerHead > 16) {
    issues.push({ field: 'nozzlesPerHead', message: '每个机头的吸嘴数量必须为 1–16 的整数' })
  }
  if (!Number.isInteger(structure.topCameraCount) || structure.topCameraCount < 0 || structure.topCameraCount > 8) {
    issues.push({ field: 'topCameraCount', message: '顶部相机数量必须为 0–8 的整数' })
  }
  if (!Number.isInteger(structure.bottomCameraCount) || structure.bottomCameraCount < 0 || structure.bottomCameraCount > 8) {
    issues.push({ field: 'bottomCameraCount', message: '底部相机数量必须为 0–8 的整数' })
  }
  return issues
}

/** Mechanical topology creates requirements; controller resources are assigned later. */
export function deriveRequiredAxes(structure: MachineStructure): string[] {
  const axes = ['X', 'Y']
  if (structure.headCount > 0) {
    axes.push('Z')
    axes.push('C')
  }
  return axes
}
