export type MachineTopology = 'gantry' | 'custom'

export interface MachineStructure {
  name: string
  topology: MachineTopology
  headCount: number
  nozzlesPerHead: number
  topCameraId: string | null
  bottomCameraId: string | null
}

export interface MachineStructureIssue {
  field: keyof MachineStructure
  message: string
}

export const defaultMachineStructure: MachineStructure = {
  name: '新建贴片机',
  topology: 'gantry',
  headCount: 1,
  nozzlesPerHead: 1,
  topCameraId: null,
  bottomCameraId: null
}

export function validateMachineStructure(
  structure: MachineStructure
): MachineStructureIssue[] {
  const issues: MachineStructureIssue[] = []
  if (!structure.name.trim()) {
    issues.push({ field: 'name', message: '请输入机器名称' })
  }
  if (!Number.isInteger(structure.headCount) || structure.headCount < 1 || structure.headCount > 8) {
    issues.push({ field: 'headCount', message: '机头数量必须为 1–8 的整数' })
  }
  if (!Number.isInteger(structure.nozzlesPerHead) || structure.nozzlesPerHead < 1 || structure.nozzlesPerHead > 16) {
    issues.push({ field: 'nozzlesPerHead', message: '每个机头的吸嘴数量必须为 1–16 的整数' })
  }
  return issues
}

/** Mechanical topology creates requirements; each nozzle gets its own rotation axis. */
export function deriveRequiredAxes(structure: MachineStructure): string[] {
  const axes = ['X', 'Y']
  if (structure.headCount > 0) {
    axes.push('Z')
    const nozzleCount = Math.max(1, structure.headCount * structure.nozzlesPerHead)
    for (let index = 1; index <= Math.min(nozzleCount, 2); index++) axes.push(`C${index}`)
  }
  return axes
}
