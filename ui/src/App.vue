<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { openPnpApi, type AxisConfig, type CameraDevice, type CameraInfo, type LengthValue, type MachineStatus } from './api/openpnp'
import { defaultMachineStructure, deriveRequiredAxes, validateMachineStructure, type HeadStructure } from './domain/machine-structure'
import {
  Activity, AlertOctagon, ArrowDown, ArrowLeft, ArrowRight, ArrowUp, Camera, Check,
  ChevronDown, CircuitBoard, Cpu, Eye, ExternalLink, Layers3, Link2, ListChecks, Package, Settings,
  ShieldCheck, SlidersHorizontal, Video, Wifi, Wrench, Move, Boxes, Cog, GripVertical, Download
} from 'lucide-vue-next'

type Category = { id: string; title: string; icon: any; mode: 'new' | 'legacy'; description: string }
const categories: Category[] = [
  { id: 'pcb', title: 'PCB任务', icon: CircuitBoard, mode: 'legacy', description: 'PCB 导入、元件位号、任务生成与生产执行继续使用 OpenPnP 原有任务业务。' },
  { id: 'feeders', title: '飞达管理', icon: Layers3, mode: 'legacy', description: '飞达类型、槽位、物料绑定和校准暂时沿用原有飞达配置与业务逻辑。' },
  { id: 'parts', title: '元件管理', icon: Package, mode: 'legacy', description: '元件、封装、物料数据暂时沿用原有 Parts / Packages 数据与页面。' },
  { id: 'vision', title: '视觉配置', icon: Eye, mode: 'legacy', description: '相机高级参数与 CvPipeline 编辑器暂时沿用原版视觉业务。' },
  { id: 'machine', title: '机器配置', icon: Settings, mode: 'new', description: '新版机器结构配置；后续逐步接入主板、运动轴、坐标与标定。' },
  { id: 'system', title: '系统设置', icon: Cog, mode: 'legacy', description: '系统偏好、高级参数和诊断工具暂时沿用原版设置。' }
]
type Stage = { title: string; description: string; icon: any; sections: string[] }
const stages: Stage[] = [
  { title: '机器结构', description: '先定义机器总体结构、机头、吸嘴及相机安装关系。机器结构是后续硬件资源分配的基础。', icon: Layers3, sections: ['结构类型', '基础配置', '相机分配'] },
  { title: '主板与固件', description: '选择主板、校验引脚并同步生成固件 config.txt 与 OpenPnP machine.xml。', icon: Cpu, sections: ['主板型号', '电机引脚配置', '限位与归位', '电磁阀与辅助设备', '配置文件输出'] },
  { title: '轴配置', description: '对应原版 OpenPnP 机器轴配置，逐个轴设置类型、驱动、原点、限位与运动属性。', icon: Move, sections: ['轴列表', '属性', '主控设定', '运动属性设置'] },
  { title: '坐标与位置', description: '设置机器原点、归位位置、工作区域及机构坐标关系。', icon: SlidersHorizontal, sections: ['机器原点', '归位位置', '工作区域', '机构坐标'] },
  { title: '相机与标定', description: '配置相机并建立图像、机器和吸嘴之间的坐标关系。', icon: Camera, sections: ['相机设备', '图像预览', '毫米像素标定', '偏移标定'] },
  { title: '外围设备', description: '飞达、吸嘴、真空、气阀和照明等设备在本阶段逐步接入。', icon: Wrench, sections: ['外围设备清单', '设备接口', '功能测试'] },
  { title: '验证与发布', description: '检查配置完整性、硬件匹配和标定状态，形成可追溯配置版本。', icon: ShieldCheck, sections: ['完整性检查', '硬件检查', '配置备份', '发布记录'] }
]
const activeCategory = ref('pcb')
const activeStage = ref(0)
const activeSection = ref(0)
const activeCategoryInfo = computed(() => categories.find(item => item.id === activeCategory.value) ?? categories[0])
const currentStage = computed(() => stages[activeStage.value])
const currentSection = computed(() => currentStage.value.sections[activeSection.value] ?? currentStage.value.sections[0])
const sectionRefs = new Map<number, HTMLElement>()
const selectedMachineType = ref('龙门式')
const machineStructure = reactive({ ...defaultMachineStructure })
// 每个机头的吸嘴数量由机头结构决定：独立结构每个机头 1 个吸嘴，吸嘴对结构（往返式/翘板式）每个机头 2 个吸嘴。
const nozzlesPerHeadByStructure: Record<HeadStructure, number> = {
  independent: 1,
  reciprocating: 2,
  rocker: 2
}
watch(
  () => machineStructure.headStructure,
  structure => {
    machineStructure.nozzlesPerHead = nozzlesPerHeadByStructure[structure]
  },
  { immediate: true }
)
const motionConfig = reactive({
  kinematics: 'cartesian', xAngle: 1.8, xMicrosteps: 16, xPitch: 2, xTeeth: 20,
  yAngle: 1.8, yMicrosteps: 16, yPitch: 2, yTeeth: 20,
  zAngle: 1.8, zMicrosteps: 16, zPitch: 2, zTeeth: 20, zCamRadius: 12,
  c1Angle: 1.8, c1Microsteps: 16, c1Pitch: 8, c1Teeth: 20,
  c2Angle: 1.8, c2Microsteps: 16, c2Pitch: 8, c2Teeth: 20
})
type NozzleMotorConfig = { angle: number; microsteps: number; ratio: number; teeth: number }
const nozzleMotorConfigs = reactive<Record<number, NozzleMotorConfig>>({
  1: { angle: 1.8, microsteps: 16, ratio: 8, teeth: 20 },
  2: { angle: 1.8, microsteps: 16, ratio: 8, teeth: 20 }
})
const nozzleMotorIndexes = computed(() => Array.from({ length: Math.max(1, machineStructure.headCount * machineStructure.nozzlesPerHead) }, (_, index) => index + 1))
function nozzleMotor(index: number) {
  if (!nozzleMotorConfigs[index]) nozzleMotorConfigs[index] = { angle: 1.8, microsteps: 16, ratio: 8, teeth: 20 }
  return nozzleMotorConfigs[index]
}
type BoardProfile = { name: string; mcu: string; firmware: string; drivers: string; limits: string; mos: string; baud: string; pinStyle: string; driverId: string; driverName: string; note: string }
const boardProfiles: Record<string, BoardProfile> = {
  smoothie: { name: 'Smoothieboard v1', mcu: 'LPC1769', firmware: 'Smoothie', drivers: '5 路步进', limits: '6 路限位', mos: '4 路 MOS + 1 路扩展', baud: '115200 / 250000', pinStyle: '1.xx / 2.xx', driverId: 'DRV_SMOOTHIE', driverName: 'SmoothieDriver', note: '引脚命名与 Smoothie 模板一致。' },
  mks_sbase: { name: 'MKS SBase v1.3', mcu: 'LPC1768', firmware: 'Smoothie 兼容', drivers: '5 路 DRV8825', limits: '6 路限位', mos: '4 路 MOS + 1 路扩展', baud: '115200 / 250000', pinStyle: '1.xx / 2.xx', driverId: 'DRV_SMOOTHIE', driverName: 'SmoothieDriver', note: '引脚命名接近 Smoothie，请以主板丝印核对。' },
  skr_v14: { name: 'BTT SKR v1.4', mcu: 'LPC1768', firmware: 'Marlin / Klipper', drivers: '5 路可插拔驱动', limits: '3 路限位 + 探针', mos: '3 路 MOS', baud: '115200 / 250000', pinStyle: 'P1_xx / P2_xx', driverId: 'DRV_SKR', driverName: 'GcodeDriver', note: 'SKR 使用 P 编号引脚，不能直接套用 1.xx/2.xx 模板。' }
}
const mainboardConfig = reactive({
  boardType: 'smoothie', boardPort: 'auto', baudRate: '115200',
  xStepPin: '1.24', xDirPin: '1.23', xEnablePin: '2.0',
  yStepPin: '1.26', yDirPin: '1.25', yEnablePin: '2.1',
  zStepPin: '1.28', zDirPin: '1.27', zEnablePin: '2.2',
  c1StepPin: '1.29', c1DirPin: '1.30', c1EnablePin: '2.3',
  c2StepPin: '1.31', c2DirPin: '1.32', c2EnablePin: '2.4',
  xMaxPin: '1.25', xMinPin: '1.24', xHoming: 'max',
  yMaxPin: '1.27', yMinPin: '1.26', yHoming: 'min',
  zMaxPin: '1.29', zMinPin: '1.28', zHoming: 'max',
  topLightOutput: 'mos1', bottomLightOutput: 'mos2',
  head1VacuumOutput: 'mos3', head2VacuumOutput: 'mos4',
  pumpOutput: 'mos5', auxOutput: 'mos6',
  auxButton1: 'disabled', auxButton2: 'disabled'
})
const currentBoardProfile = computed(() => boardProfiles[mainboardConfig.boardType] ?? boardProfiles.smoothie)
type BoardLogLevel = 'info' | 'success' | 'error'
type BoardLogEntry = { time: string; message: string; level: BoardLogLevel }
const boardLogs = ref<BoardLogEntry[]>([])
const boardConnecting = ref(false)
function appendBoardLog(message: string, level: BoardLogLevel = 'info') {
  boardLogs.value.push({ time: new Date().toLocaleTimeString('zh-CN', { hour12: false }), message, level })
  if (boardLogs.value.length > 50) boardLogs.value.shift()
}
function clearBoardLogs() { boardLogs.value = [] }
async function connectMainboard() {
  if (boardConnecting.value) return
  boardConnecting.value = true
  const profile = currentBoardProfile.value
  const kinematics = motionConfig.kinematics === 'corexy' ? 'CoreXY' : 'Cartesian'
  appendBoardLog(`开始链接：${profile.name} · ${mainboardConfig.boardPort} · ${mainboardConfig.baudRate} · ${kinematics}`)
  try {
    const status = await openPnpApi.status()
    appendBoardLog(`本地 OpenPnP 服务连接成功：机器${status.available ? '已就绪' : '不可用'}，使能 ${status.enabled ? '是' : '否'}，回零 ${status.homed ? '是' : '否'}`, 'success')
    appendBoardLog('串口与驱动器连接仍由原版 OpenPnP 机器驱动执行。')
  }
  catch (error) {
    appendBoardLog(`本地 OpenPnP 服务连接失败：${error instanceof Error ? error.message : '未知错误'}`, 'error')
  }
  finally {
    boardConnecting.value = false
  }
}
const outputOptions = [
  { value: 'mos1', label: 'MOS1 (2.4)' },
  { value: 'mos2', label: 'MOS2 (2.5 PWM)' },
  { value: 'mos3', label: 'MOS3 / 风扇 (2.6)' },
  { value: 'mos4', label: 'MOS4 / 热端 (2.7)' },
  { value: 'mos5', label: 'MOS5 / 气泵' },
  { value: 'mos6', label: 'MOS6 / 扩展' },
  { value: 'disabled', label: '不启用' }
]
const auxButtonOptions = [
  { value: 'disabled', label: '不启用' },
  { value: 'g28', label: 'G28 归零' },
  { value: 'topLight', label: '开关上灯' },
  { value: 'vacuum', label: '开关真空' }
]
type OutputChannelKey = 'topLightOutput' | 'bottomLightOutput' | 'head1VacuumOutput' | 'head2VacuumOutput' | 'pumpOutput' | 'auxOutput'
const outputChannels: { key: OutputChannelKey; title: string }[] = [
  { key: 'topLightOutput', title: '顶部相机补光灯 (M800/801)' },
  { key: 'bottomLightOutput', title: '底部相机补光灯 (M802/803)' },
  { key: 'head1VacuumOutput', title: '机头 1 真空阀 (M804/805)' },
  { key: 'head2VacuumOutput', title: '机头 2 真空阀 (M806/807)' },
  { key: 'pumpOutput', title: '气泵 (M808/809)' },
  { key: 'auxOutput', title: '扩展输出 (M810/811)' }
]
// 每个 MOS 通道在固件中的开关指令，测试时按所选引脚发送对应指令。
const mosTestCommands: Record<string, { on: string; off: string }> = {
  mos1: { on: 'M800', off: 'M801' },
  mos2: { on: 'M802', off: 'M803' },
  mos3: { on: 'M804', off: 'M805' },
  mos4: { on: 'M806', off: 'M807' },
  mos5: { on: 'M808', off: 'M809' },
  mos6: { on: 'M810', off: 'M811' }
}
// 所有引脚下拉框按当前主板型号加载全板可引用引脚（Smoothie 1.0–1.31 / 2.0–2.9，SKR P1_xx / P2_xx）。
const limitPinOptions = computed(() => {
  const pStyle = currentBoardProfile.value.pinStyle.startsWith('P')
  const names: string[] = []
  for (let bank = 1; bank <= 2; bank++) {
    const max = bank === 1 ? 31 : 9
    for (let index = 0; index <= max; index++) {
      names.push(pStyle ? `P${bank}_${index}` : `${bank}.${index}`)
    }
  }
  return names
})
// MOS 引脚已由带功能标签的 MOS 选项覆盖，其余全板引脚追加到输出下拉框。
const mosPinNames = ['2.4', '2.5', '2.6', '2.7', '2.8', '2.9']
const outputPinOptions = computed(() => [
  ...outputOptions.filter(option => option.value !== 'disabled'),
  ...limitPinOptions.value
    .filter(pin => !mosPinNames.includes(pin))
    .map(pin => ({ value: pin, label: pin })),
  { value: 'disabled', label: '不启用' }
])
const limitPinDefaults: Record<string, string> = {
  xMaxPin: '1.25', xMinPin: '1.24', yMaxPin: '1.27', yMinPin: '1.26', zMaxPin: '1.29', zMinPin: '1.28'
}
const outputPinDefaults: Record<OutputChannelKey, string> = {
  topLightOutput: 'mos1', bottomLightOutput: 'mos2', head1VacuumOutput: 'mos3',
  head2VacuumOutput: 'mos4', pumpOutput: 'mos5', auxOutput: 'mos6'
}
function convertPinName(pin: string, pStyle: boolean) {
  if (pStyle) {
    const match = pin.match(/^(\d+)\.(\d+)$/)
    return match ? `P${match[1]}_${match[2]}` : pin
  }
  const match = pin.match(/^P(\d+)_(\d+)$/)
  return match ? `${match[1]}.${match[2]}` : pin
}
// 切换主板后把引脚名转换为当前命名规则；未选择或不可用时回到该功能的常用引脚。
function normalizePinsForBoard() {
  const pStyle = currentBoardProfile.value.pinStyle.startsWith('P')
  const valid = new Set(limitPinOptions.value)
  for (const field of Object.keys(limitPinDefaults)) {
    const converted = convertPinName(mainboardConfig[field as keyof typeof mainboardConfig], pStyle)
    mainboardConfig[field as keyof typeof mainboardConfig] = valid.has(converted)
      ? converted
      : convertPinName(limitPinDefaults[field], pStyle)
  }
  for (const channel of outputChannels) {
    const value = mainboardConfig[channel.key]
    if (value === 'disabled' || value in mosTestCommands) continue
    const converted = convertPinName(value, pStyle)
    mainboardConfig[channel.key] = valid.has(converted) ? converted : outputPinDefaults[channel.key]
  }
}
watch(() => mainboardConfig.boardType, () => normalizePinsForBoard())
const openOutputMenu = ref<OutputChannelKey | null>(null)
const outputTesting = ref<OutputChannelKey | null>(null)
const outputActive = reactive<Record<string, boolean>>({})
const outputTestStatus = ref('')
function outputOptionLabel(value: string) {
  return outputPinOptions.value.find(option => option.value === value)?.label ?? value
}
function toggleOutputMenu(key: OutputChannelKey) {
  openOutputMenu.value = openOutputMenu.value === key ? null : key
}
function closeOutputMenu() { openOutputMenu.value = null }
function selectOutput(key: OutputChannelKey, value: string) {
  mainboardConfig[key] = value
  outputActive[key] = false
  openOutputMenu.value = null
  outputTestStatus.value = ''
}
async function toggleOutputTest(key: OutputChannelKey) {
  const selection = mainboardConfig[key]
  const commands = mosTestCommands[selection]
  if (!commands || outputTesting.value) return
  const enable = !outputActive[key]
  outputTesting.value = key
  outputTestStatus.value = ''
  try {
    await openPnpApi.testOutput(enable ? commands.on : commands.off)
    outputActive[key] = enable
    outputTestStatus.value = `${outputOptionLabel(selection)} 已发送 ${enable ? commands.on : commands.off}（${enable ? '开' : '关'}）`
  }
  catch (error) {
    outputTestStatus.value = error instanceof Error ? error.message : '测试指令发送失败'
  }
  finally {
    outputTesting.value = null
  }
}
function mosCommandLines(selection: string, mos: string, on: string, off: string) {
  if (selection !== mos) return [] as string[]
  return [`switch.${mos}.output_on_command ${on}`, `switch.${mos}.output_off_command ${off}`, '']
}
const exportStatus = ref('')
const saveStatus = ref('')
const applyStatus = ref('')
const applying = ref(false)
const structureIssues = computed(() => validateMachineStructure(machineStructure))
const requiredAxes = computed(() => deriveRequiredAxes(machineStructure))
// 独立吸嘴：每个吸嘴一个 Z 轴；吸嘴对（往返式/翘板式）：每对共用一个 Z 轴。
const zAxisCount = computed(() => {
  const nozzleCount = Math.max(1, machineStructure.headCount * machineStructure.nozzlesPerHead)
  return machineStructure.headStructure === 'independent' ? nozzleCount : Math.ceil(nozzleCount / 2)
})
// 沿用原版 HeadSolutions 的三种吸嘴结构
const headStructureHints: Record<HeadStructure, string> = {
  independent: '独立吸嘴单元：每个吸嘴拥有其专用的 Z 轴电机。',
  reciprocating: '往返式吸嘴对：每对吸嘴共用一个 Z 轴电机，一升一降，通过齿轮、齿条或同步带负耦合。',
  rocker: '翘板式吸嘴对：每对吸嘴共用一个 Z 轴电机，由旋转凸轮向下推、弹簧向上拉。'
}
const headStructureHint = computed(() => headStructureHints[machineStructure.headStructure])
const machineStatus = ref<MachineStatus | null>(null)
const machineCameras = ref<CameraInfo[]>([])
const cameraDevices = ref<CameraDevice[]>([])
const apiConnected = ref(false)
const apiError = ref('')
const legacyOpenStatus = ref('')
const legacyMirrorError = ref(false)
const legacyFrameTick = ref(Date.now())
const frameTick = ref(Date.now())
let refreshTimer: number | undefined
let frameTimer: number | undefined
const topCameraInfo = computed(() => cameraDevices.value.find(device => device.id === machineStructure.topCameraId) ?? null)
const bottomCameraInfo = computed(() => cameraDevices.value.find(device => device.id === machineStructure.bottomCameraId) ?? null)
// 操作面板不再提供相机选择，直接显示机器配置中选定的相机画面（优先顶部相机）。
const operationCamera = computed(() => topCameraInfo.value ?? bottomCameraInfo.value)
// 已应用配置的相机由 OpenPnP 自身持有设备，直接打开物理设备会冲突（取不到画面），
// 因此优先通过 OpenPnP 相机 C1/C2 取流，仅在尚未应用配置时回退到物理设备取流。
const operationMachineCamera = computed(() => {
  const top = topCameraInfo.value
  const bottom = bottomCameraInfo.value
  const role = top ? 'C1' : bottom ? 'C2' : null
  const name = top?.name ?? bottom?.name
  if (!role || !name) return null
  return machineCameras.value.find(camera => camera.id === role && camera.name === name) ?? null
})
const operationCameraFrameUrl = computed(() => {
  if (operationMachineCamera.value) return openPnpApi.frameUrl(operationMachineCamera.value.id) + '?t=' + frameTick.value
  return operationCamera.value ? openPnpApi.deviceFrameUrl(operationCamera.value.id) + '?t=' + frameTick.value : ''
})
const cameraFrameFailed = ref(false)
let cameraRetryTimer: number | undefined
watch(() => operationCamera.value?.id, () => {
  cameraFrameFailed.value = false
  if (cameraRetryTimer !== undefined) { window.clearTimeout(cameraRetryTimer); cameraRetryTimer = undefined }
})
// 相机取流首次请求可能仍在初始化，失败后延迟重试，避免一次失败就永久停在占位图。
function handleCameraFrameError() {
  cameraFrameFailed.value = true
  if (cameraRetryTimer !== undefined) window.clearTimeout(cameraRetryTimer)
  cameraRetryTimer = window.setTimeout(() => {
    cameraRetryTimer = undefined
    if (!operationCamera.value || !apiConnected.value) return
    frameTick.value = Date.now()
    cameraFrameFailed.value = false
  }, 1000)
}
function handleCameraFrameLoad() {
  cameraFrameFailed.value = false
  if (cameraRetryTimer !== undefined) { window.clearTimeout(cameraRetryTimer); cameraRetryTimer = undefined }
}
// 未重构模块直接镜像原版 Swing 页面，业务逻辑仍由原版处理。
const legacyMirrorUrl = computed(() => apiConnected.value && activeCategoryInfo.value.mode === 'legacy'
  ? openPnpApi.legacyFrameUrl(activeCategoryInfo.value.id) + '?t=' + legacyFrameTick.value
  : '')
function stepsPerMm(angle: number, microsteps: number, pitch: number, teeth: number) {
  return Number.isFinite(angle) && angle > 0 && pitch > 0 && teeth > 0 ? ((360 / angle) * microsteps / (pitch * teeth)).toFixed(4) : '0.0000'
}
// 翘板结构：Z 轴由凸轮半径决定行程（每转位移 = 2π × 凸轮半径），不使用丝杆导程/齿数。
function zStepsPerMm() {
  if (machineStructure.headStructure === 'rocker') {
    const radius = motionConfig.zCamRadius
    return Number.isFinite(radius) && radius > 0 && motionConfig.zAngle > 0 && motionConfig.zMicrosteps > 0
      ? ((360 / motionConfig.zAngle) * motionConfig.zMicrosteps / (2 * Math.PI * radius)).toFixed(4)
      : '0.0000'
  }
  return stepsPerMm(motionConfig.zAngle, motionConfig.zMicrosteps, motionConfig.zPitch, motionConfig.zTeeth)
}
const workspaceRef = ref<HTMLElement | null>(null)
const operationWidth = ref(Number(localStorage.getItem('openpnp.operationPanelWidth')) || 390)
const isResizing = ref(false)
const workspaceStyle = computed(() => ({ '--operation-width': `${operationWidth.value}px` }))
function clampOperationWidth(width: number) {
  const workspace = workspaceRef.value
  if (!workspace || window.innerWidth <= 850) return
  const available = workspace.clientWidth - 24 - 8
  const maxWidth = Math.min(520, Math.max(300, available - 420))
  operationWidth.value = Math.round(Math.min(Math.max(width, 280), maxWidth))
}
function startResize(event: PointerEvent) {
  if (window.innerWidth <= 850) return
  isResizing.value = true
  ;(event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId)
  window.addEventListener('pointermove', resizeOperationPanel)
  window.addEventListener('pointerup', stopResize, { once: true })
}
function resizeOperationPanel(event: PointerEvent) {
  const workspace = workspaceRef.value
  if (!workspace || !isResizing.value) return
  clampOperationWidth(event.clientX - workspace.getBoundingClientRect().left - 12)
}
function stopResize() {
  isResizing.value = false
  window.removeEventListener('pointermove', resizeOperationPanel)
}
function handleWindowResize() { clampOperationWidth(operationWidth.value) }
function assignTopCamera(id: string) {
  machineStructure.topCameraId = id || null
  if (!id) return
  if (machineStructure.bottomCameraId === id) machineStructure.bottomCameraId = null
}
function assignBottomCamera(id: string) {
  machineStructure.bottomCameraId = id || null
  if (!id) return
  if (machineStructure.topCameraId === id) machineStructure.topCameraId = null
}
async function openLegacyModulePage(moduleId: string) {
  try {
    await openPnpApi.openLegacyModule(moduleId)
    legacyOpenStatus.value = '已在 OpenPnP 原版窗口中切换到对应业务页面'
  }
  catch (error) {
    legacyOpenStatus.value = error instanceof Error ? error.message : '原版窗口连接失败'
  }
}
function selectCategory(id: string) {
  activeCategory.value = id; activeStage.value = 0; activeSection.value = 0
  legacyOpenStatus.value = ''; legacyMirrorError.value = false
}
function setSectionRef(index: number, element: Element | null) {
  if (element instanceof HTMLElement) sectionRefs.set(index, element)
}
function scrollToSection(index: number) {
  activeSection.value = index
  requestAnimationFrame(() => sectionRefs.get(index)?.scrollIntoView({ behavior: 'smooth', block: 'start' }))
}
function selectStage(index: number) { activeStage.value = index; activeSection.value = 0; window.scrollTo({ top: 0, behavior: 'smooth' }) }
function downloadFile(filename: string, content: string, type = 'text/plain;charset=utf-8') {
  const url = URL.createObjectURL(new Blob([content], { type }))
  const link = document.createElement('a'); link.href = url; link.download = filename; link.click(); URL.revokeObjectURL(url)
}
function buildConfigTxt() {
  const p = currentBoardProfile.value
  const lines = [
    '# OpenPnP 主板配置（由新版配置工作台生成）', `# 主板: ${p.name}`, `# 机器: ${machineStructure.name}`, `# 需求运动轴: ${requiredAxes.value.join(', ')}`, '',
    '## 运动学与步进配置', `arm_solution                                 ${motionConfig.kinematics}`, `alpha_steps_per_mm                           ${stepsPerMm(motionConfig.xAngle, motionConfig.xMicrosteps, motionConfig.xPitch, motionConfig.xTeeth)}`, `beta_steps_per_mm                            ${stepsPerMm(motionConfig.yAngle, motionConfig.yMicrosteps, motionConfig.yPitch, motionConfig.yTeeth)}`, `gamma_steps_per_mm                           ${zStepsPerMm()}`, '',
    '## 步进电机引脚', `alpha_step_pin                               ${mainboardConfig.xStepPin}`, `alpha_dir_pin                                ${mainboardConfig.xDirPin}`, `alpha_en_pin                                 ${mainboardConfig.xEnablePin}`, '',
    `beta_step_pin                                ${mainboardConfig.yStepPin}`, `beta_dir_pin                                 ${mainboardConfig.yDirPin}`, `beta_en_pin                                  ${mainboardConfig.yEnablePin}`, '',
    `gamma_step_pin                               ${mainboardConfig.zStepPin}`, `gamma_dir_pin                                ${mainboardConfig.zDirPin}`, `gamma_en_pin                                 ${mainboardConfig.zEnablePin}`, '',
    ...(zAxisCount.value > 1 ? [`# 额外 Z 轴: ${Array.from({ length: zAxisCount.value - 1 }, (_, index) => `Z${index + 2}`).join(', ')}（独立吸嘴结构，需按主板扩展驱动分配引脚）`, ''] : []),
    `delta_step_pin                               ${mainboardConfig.c1StepPin}`, `delta_dir_pin                                ${mainboardConfig.c1DirPin}`, `delta_en_pin                                 ${mainboardConfig.c1EnablePin}`, '',
    ...(requiredAxes.value.includes('C2') ? [`epsilon_step_pin                             ${mainboardConfig.c2StepPin}`, `epsilon_dir_pin                              ${mainboardConfig.c2DirPin}`, `epsilon_en_pin                               ${mainboardConfig.c2EnablePin}`, ''] : []),
    `z_motor_steps_per_mm                        ${zStepsPerMm()}`,
    `c1_motor_steps_per_degree                   ${stepsPerMm(motionConfig.c1Angle, motionConfig.c1Microsteps, motionConfig.c1Pitch, motionConfig.c1Teeth)}`,
    ...(requiredAxes.value.includes('C2') ? [`c2_motor_steps_per_degree                   ${stepsPerMm(motionConfig.c2Angle, motionConfig.c2Microsteps, motionConfig.c2Pitch, motionConfig.c2Teeth)}`] : []),
    '## 限位与归位',
    `alpha_min_endstop                            ${mainboardConfig.xMinPin}^`,
    `alpha_max_endstop                            ${mainboardConfig.xMaxPin}^`,
    `beta_min_endstop                             ${mainboardConfig.yMinPin}^`,
    `beta_max_endstop                             ${mainboardConfig.yMaxPin}^`,
    `gamma_min_endstop                            ${mainboardConfig.zMinPin}^`,
    `gamma_max_endstop                            ${mainboardConfig.zMaxPin}^`,
    `alpha_homing_direction                       ${mainboardConfig.xHoming === 'max' ? 'home_to_max' : 'home_to_min'}`,
    `beta_homing_direction                        ${mainboardConfig.yHoming === 'max' ? 'home_to_max' : 'home_to_min'}`,
    `gamma_homing_direction                       ${mainboardConfig.zHoming === 'max' ? 'home_to_max' : 'home_to_min'}`,
    '',
    '## 电磁阀与辅助输出',
    ...mosCommandLines(mainboardConfig.topLightOutput, 'mos1', 'M800', 'M801'),
    ...mosCommandLines(mainboardConfig.bottomLightOutput, 'mos2', 'M802', 'M803'),
    ...mosCommandLines(mainboardConfig.head1VacuumOutput, 'mos3', 'M804', 'M805'),
    ...mosCommandLines(mainboardConfig.head2VacuumOutput, 'mos4', 'M806', 'M807'),
    ...mosCommandLines(mainboardConfig.pumpOutput, 'mos5', 'M808', 'M809'),
    ...mosCommandLines(mainboardConfig.auxOutput, 'mos6', 'M810', 'M811'),
    ...(mainboardConfig.auxButton1 !== 'disabled' ? [`# 扩展物理按键 1: ${auxButtonOptions.find(o => o.value === mainboardConfig.auxButton1)?.label ?? ''}`, ''] : []),
    ...(mainboardConfig.auxButton2 !== 'disabled' ? [`# 扩展物理按键 2: ${auxButtonOptions.find(o => o.value === mainboardConfig.auxButton2)?.label ?? ''}`, ''] : []),
    '## 系统安全', 'endstops_enable                              true', 'homing_order                                 ZXY', `uart0.baud_rate                              ${mainboardConfig.baudRate}`
  ]
  return lines.join('\n')
}
function escapeXml(value: string) {
  return value.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')
}
// 顶部相机挂载在机头（Looking Down），底部相机挂载在机器（Looking Up）；未选择时不生成相机配置。
function cameraXml(device: CameraDevice | null, id: string, looking: 'Up' | 'Down') {
  if (!device) return ''
  const cameraClass = device.source === 'openpnp'
    ? 'org.openpnp.machine.reference.camera.OpenPnpCaptureCamera'
    : 'org.openpnp.machine.reference.camera.Webcams'
  // 属性名必须遵循 simple-xml 的 HyphenStyle（unique-id / format-id / device-id），
  // 并补齐 units-per-pixel 与 format-id，否则 OpenPnP 无法加载或打开相机。
  const deviceAttribute = device.source === 'openpnp'
    ? `unique-id="${escapeXml(device.id)}" format-id="1"`
    : `device-id="${escapeXml(device.id)}"`
  return `<camera class="${cameraClass}" id="${id}" name="${escapeXml(device.name)}" looking="${looking}" ${deviceAttribute}>
        <units-per-pixel units="Millimeters" x="0.04233" y="0.04233" z="0.0" rotation="0.0"/>
      </camera>`
}
function buildMachineXml() {
  const p = currentBoardProfile.value
  const secondNozzle = requiredAxes.value.includes('C2')
  const topCamera = cameraXml(topCameraInfo.value, 'C1', 'Down')
  const bottomCamera = cameraXml(bottomCameraInfo.value, 'C2', 'Up')
  return `<!-- OpenPnP machine.xml 配置片段，由新版配置工作台生成 -->
<openpnp-machine>
  <machine class="org.openpnp.machine.reference.ReferenceMachine">
    <axes>
      <axis class="org.openpnp.machine.reference.axis.ReferenceControllerAxis" id="AX_X" name="X" type="X" />
      <axis class="org.openpnp.machine.reference.axis.ReferenceControllerAxis" id="AX_Y" name="Y" type="Y" />
      ${Array.from({ length: zAxisCount.value }, (_, index) => `<axis class="org.openpnp.machine.reference.axis.ReferenceControllerAxis" id="AX_Z${index + 1}" name="Z${index + 1}" type="Z" />`).join('\n      ')}
      <axis class="org.openpnp.machine.reference.axis.ReferenceControllerAxis" id="AX_C1" name="C1" type="Rotation" />
      ${secondNozzle ? '<axis class="org.openpnp.machine.reference.axis.ReferenceControllerAxis" id="AX_C2" name="C2" type="Rotation" />' : ''}
    </axes>
    ${bottomCamera ? `<cameras>
      ${bottomCamera}
    </cameras>` : ''}
    <heads><head class="org.openpnp.machine.reference.ReferenceHead" id="H1" name="H1">${topCamera ? `<cameras>${topCamera}</cameras>` : ''}<nozzles>
      <nozzle class="org.openpnp.machine.reference.ReferenceNozzle" id="N1" name="N1" axis-X-id="AX_X" axis-Y-id="AX_Y" axis-Z-id="AX_Z1" axis-rotation-id="AX_C1">
        <head-offsets units="Millimeters" x="0.0" y="0.0" z="0.0" rotation="0.0"/>
      </nozzle>
      ${secondNozzle ? `<nozzle class="org.openpnp.machine.reference.ReferenceNozzle" id="N2" name="N2" axis-X-id="AX_X" axis-Y-id="AX_Y" axis-Z-id="${machineStructure.headStructure === 'independent' ? 'AX_Z2' : 'AX_Z1'}" axis-rotation-id="AX_C2">
        <head-offsets units="Millimeters" x="0.0" y="0.0" z="0.0" rotation="0.0"/>
      </nozzle>` : ''}
    </nozzles></head></heads>
    <drivers><driver class="org.openpnp.machine.reference.driver.GcodeDriver" id="${p.driverId}" name="${p.driverName}" baud="${mainboardConfig.baudRate}"><!-- X/Y/Z steps/mm: ${stepsPerMm(motionConfig.xAngle, motionConfig.xMicrosteps, motionConfig.xPitch, motionConfig.xTeeth)} / ${stepsPerMm(motionConfig.yAngle, motionConfig.yMicrosteps, motionConfig.yPitch, motionConfig.yTeeth)} / ${zStepsPerMm()} --></driver></drivers>
  </machine>
</openpnp-machine>`
}
function downloadMainboardConfig() {
  const base = machineStructure.name.trim() || 'openpnp'
  downloadFile(`${base}-config.txt`, buildConfigTxt())
  downloadFile(`${base}-machine.xml`, buildMachineXml(), 'application/xml;charset=utf-8')
  exportStatus.value = 'config.txt 与 machine.xml 已生成'
}
const CONFIG_STORAGE_KEY = 'openpnp.workbenchConfig'
// 轴配置：对应原版 OpenPnP 机器轴业务，字段与 AxisConfigurationWizard 保持一致。
type AxisDraft = AxisConfig & {
  homeCoordinate: LengthValue
  softLimitLow: LengthValue
  softLimitHigh: LengthValue
  safeZoneLow: LengthValue
  safeZoneHigh: LengthValue
  feedratePerSecond: LengthValue
  accelerationPerSecond2: LengthValue
  softLimitLowEnabled: boolean
  softLimitHighEnabled: boolean
  safeZoneLowEnabled: boolean
  safeZoneHighEnabled: boolean
  invertLinearRotational: boolean
  limitRotation: boolean
  wrapAroundRotation: boolean
  resolution: number
  stepsPerUnit: number
  pending?: boolean
}
const axes = ref<AxisDraft[]>([])
const selectedAxisId = ref('')
const selectedAxis = computed(() => axes.value.find(axis => axis.id === selectedAxisId.value) ?? null)
const axisLoadStatus = ref('')
const feedRatePerMinute = computed(() => (selectedAxis.value?.feedratePerSecond.value ?? 0) * 60)
function normalizeAxis(axis: AxisConfig): AxisDraft {
  const units = axis.units ?? 'Millimeters'
  const length = (value?: LengthValue | null): LengthValue => value ?? { value: 0, units }
  return {
    ...axis,
    homeCoordinate: length(axis.homeCoordinate),
    softLimitLow: length(axis.softLimitLow),
    softLimitHigh: length(axis.softLimitHigh),
    safeZoneLow: length(axis.safeZoneLow),
    safeZoneHigh: length(axis.safeZoneHigh),
    feedratePerSecond: length(axis.feedratePerSecond),
    accelerationPerSecond2: length(axis.accelerationPerSecond2),
    softLimitLowEnabled: axis.softLimitLowEnabled ?? false,
    softLimitHighEnabled: axis.softLimitHighEnabled ?? false,
    safeZoneLowEnabled: axis.safeZoneLowEnabled ?? false,
    safeZoneHighEnabled: axis.safeZoneHighEnabled ?? false,
    invertLinearRotational: axis.invertLinearRotational ?? false,
    limitRotation: axis.limitRotation ?? false,
    wrapAroundRotation: axis.wrapAroundRotation ?? false,
    resolution: axis.resolution ?? 0.0001,
    stepsPerUnit: axis.stepsPerUnit ?? 0
  }
}
function readAxisDrafts(): Record<string, AxisDraft> {
  const raw = localStorage.getItem(CONFIG_STORAGE_KEY)
  if (!raw) return {}
  try {
    const snapshot = JSON.parse(raw) as Partial<WorkbenchSnapshot>
    const drafts: Record<string, AxisDraft> = {}
    for (const axis of snapshot.axes ?? []) drafts[axis.id] = axis
    return drafts
  }
  catch { return {} }
}
// 轴列表以机器结构为准补齐吸嘴旋转轴：数量必须与前面设置的吸嘴数量一致。
// 尚未写入机器的轴标记为“待应用”，应用配置并重启 OpenPnP 后转为真实轴。
function ensureNozzleAxes() {
  const requiredRotations = requiredAxes.value.filter(name => name.startsWith('C'))
  const requiredSet = new Set(requiredRotations)
  axes.value = axes.value.filter(axis => !axis.pending || requiredSet.has(axis.name))
  const drafts = readAxisDrafts()
  for (const name of requiredRotations) {
    if (axes.value.some(axis => axis.name === name)) continue
    const id = `AX_${name}`
    const template = axes.value.find(axis => axis.type === 'Rotation')
    const base: AxisDraft = template
      ? JSON.parse(JSON.stringify(template)) as AxisDraft
      : normalizeAxis({ id, name, type: 'Rotation', controller: true })
    base.id = id
    base.name = name
    base.pending = true
    axes.value.push({ ...base, ...(drafts[id] ?? {}) })
  }
  if (!axes.value.some(axis => axis.id === selectedAxisId.value)) selectedAxisId.value = axes.value[0]?.id ?? ''
}
async function refreshAxes() {
  try {
    const list = await openPnpApi.axes()
    const drafts = readAxisDrafts()
    axes.value = list.map(axis => ({ ...normalizeAxis(axis), ...(drafts[axis.id] ?? {}) }))
    ensureNozzleAxes()
    axisLoadStatus.value = ''
  }
  catch (error) {
    axisLoadStatus.value = `轴配置加载失败：${error instanceof Error ? error.message : '未知错误'}`
  }
}
function updateStepsPerUnit(axis: AxisDraft, raw: string) {
  const steps = Number(raw)
  if (Number.isFinite(steps) && steps > 0) axis.resolution = Number((1 / steps).toFixed(6))
}
type WorkbenchSnapshot = {
  machineStructure: typeof machineStructure
  motionConfig: typeof motionConfig
  mainboardConfig: typeof mainboardConfig
  nozzleMotorConfigs: Record<number, NozzleMotorConfig>
  selectedMachineType: string
  axes: AxisDraft[]
}
// 保存页面数据到本地，下次启动时回填各业务输入框。
function saveWorkbenchConfig() {
  const snapshot: WorkbenchSnapshot = {
    machineStructure: { ...machineStructure },
    motionConfig: { ...motionConfig },
    mainboardConfig: { ...mainboardConfig },
    nozzleMotorConfigs: JSON.parse(JSON.stringify(nozzleMotorConfigs)) as Record<number, NozzleMotorConfig>,
    selectedMachineType: selectedMachineType.value,
    axes: JSON.parse(JSON.stringify(axes.value)) as AxisDraft[]
  }
  localStorage.setItem(CONFIG_STORAGE_KEY, JSON.stringify(snapshot))
  saveStatus.value = `已保存 ${new Date().toLocaleTimeString('zh-CN', { hour12: false })}`
}
function loadWorkbenchConfig() {
  const raw = localStorage.getItem(CONFIG_STORAGE_KEY)
  if (!raw) return
  try {
    const snapshot = JSON.parse(raw) as Partial<WorkbenchSnapshot>
    if (snapshot.machineStructure) Object.assign(machineStructure, snapshot.machineStructure)
    if (snapshot.motionConfig) Object.assign(motionConfig, snapshot.motionConfig)
    if (snapshot.mainboardConfig) Object.assign(mainboardConfig, snapshot.mainboardConfig)
    if (snapshot.nozzleMotorConfigs) {
      for (const [key, value] of Object.entries(snapshot.nozzleMotorConfigs)) nozzleMotorConfigs[Number(key)] = value
    }
    if (snapshot.selectedMachineType) selectedMachineType.value = snapshot.selectedMachineType
    // 吸嘴数量始终由机头结构推导，避免加载到过期值。
    machineStructure.nozzlesPerHead = nozzlesPerHeadByStructure[machineStructure.headStructure] ?? 1
    saveStatus.value = '已加载上次保存的配置'
  } catch {
    localStorage.removeItem(CONFIG_STORAGE_KEY)
  }
}
// 应用：把生成的 machine.xml 与 config.txt 写入 OpenPnP 配置目录。
async function applyWorkbenchConfig() {
  if (applying.value) return
  if (structureIssues.value.length) {
    applyStatus.value = '请先修正机器结构参数'
    return
  }
  applying.value = true
  applyStatus.value = ''
  try {
    const result = await openPnpApi.applyConfig(buildMachineXml(), buildConfigTxt())
    applyStatus.value = `已写入 ${result.directory}`
  }
  catch (error) {
    applyStatus.value = `应用失败：${error instanceof Error ? error.message : '未知错误'}`
  }
  finally {
    applying.value = false
  }
}
async function refreshMachineData() {
  try {
    machineStatus.value = await openPnpApi.status()
    machineCameras.value = await openPnpApi.cameras()
    apiConnected.value = true; apiError.value = ''; legacyFrameTick.value = Date.now()
  } catch (error) { apiConnected.value = false; apiError.value = error instanceof Error ? error.message : '本地服务不可用' }
}
// 枚举操作系统中的相机设备，供顶部/底部相机列表框选择。
async function refreshCameraDevices() {
  try {
    const devices = await openPnpApi.cameraDevices()
    cameraDevices.value = devices
    if (machineStructure.topCameraId && !devices.some(device => device.id === machineStructure.topCameraId)) machineStructure.topCameraId = null
    if (machineStructure.bottomCameraId && !devices.some(device => device.id === machineStructure.bottomCameraId)) machineStructure.bottomCameraId = null
  } catch { /* 设备枚举失败时保持未选择状态 */ }
}
watch(() => requiredAxes.value.join(','), () => ensureNozzleAxes())
watch(operationWidth, width => localStorage.setItem('openpnp.operationPanelWidth', String(width)))
onMounted(() => {
  clampOperationWidth(operationWidth.value)
  loadWorkbenchConfig()
  normalizePinsForBoard()
  void refreshMachineData()
  void refreshCameraDevices()
  void refreshAxes()
  refreshTimer = window.setInterval(() => void refreshMachineData(), 2500)
  // 相机画面独立刷新，保证已配置相机时有连续的实时图像。
  frameTimer = window.setInterval(() => {
    if (operationCamera.value && apiConnected.value && !cameraFrameFailed.value) frameTick.value = Date.now()
  }, 300)
  window.addEventListener('resize', handleWindowResize)
  document.addEventListener('click', closeOutputMenu)
})
onUnmounted(() => {
  if (refreshTimer !== undefined) window.clearInterval(refreshTimer)
  if (frameTimer !== undefined) window.clearInterval(frameTimer)
  if (cameraRetryTimer !== undefined) window.clearTimeout(cameraRetryTimer)
  window.removeEventListener('resize', handleWindowResize)
  window.removeEventListener('pointermove', resizeOperationPanel)
  document.removeEventListener('click', closeOutputMenu)
})
</script>

<template>
  <div class="app-shell">
    <header class="topbar">
      <div class="brand"><div class="brand-mark"><Settings :size="20" /></div><div class="brand-name">OpenPnP</div><span class="brand-divider"></span><div class="brand-caption">贴片机工作台</div></div>
      <div class="topbar-right"><span class="connection-pill"><i class="status-dot" :class="{ online: apiConnected }"></i>{{ apiConnected ? '设备服务已连接' : '等待设备连接' }}</span><span class="mode-pill">生产工作台 <ChevronDown :size="14" /></span></div>
    </header>
    <main ref="workspaceRef" class="workspace" :class="{ resizing: isResizing }" :style="workspaceStyle">
      <section class="operation-panel panel">
        <div class="panel-title"><div><span class="title-icon"><Activity :size="18" /></span><h2>操作面板</h2></div><span class="ready-state" :class="{ offline: !apiConnected }">{{ apiConnected ? '设备已连接' : '待连接' }}</span></div>
        <div class="camera-card">
          <div class="camera-toolbar"><strong><Video :size="16" />实时相机画面</strong><span>{{ operationCamera?.name ?? '未配置相机' }}</span></div>
          <div class="camera-view">
            <img v-if="operationCamera && apiConnected && !cameraFrameFailed" :src="operationCameraFrameUrl" :alt="operationCamera.name" class="live-camera-image" @error="handleCameraFrameError" @load="handleCameraFrameLoad" />
            <div v-else class="camera-placeholder"><Camera :size="34" /><strong>{{ operationCamera ? (cameraFrameFailed ? '相机画面不可用' : '等待相机画面') : '尚未选择相机' }}</strong><small>{{ operationCamera ? (cameraFrameFailed ? '设备未能输出画面，请检查相机是否被其他程序占用' : '相机画面加载中') : '请在机器配置的相机分配中先选择相机' }}</small></div>
            <div class="crosshair"></div>
          </div>
        </div>
        <div class="control-card">
          <div class="section-heading"><strong>运动控制</strong><span class="muted-label">沿用原有控制核心</span></div>
          <div class="jog-layout"><div class="xy-pad">
            <span></span><button disabled aria-label="Y正向"><ArrowUp /></button><span></span>
            <button disabled aria-label="X负向"><ArrowLeft /></button><button class="center-stop" disabled>XY</button><button disabled aria-label="X正向"><ArrowRight /></button>
            <span></span><button disabled aria-label="Y负向"><ArrowDown /></button><span></span>
          </div><div class="axis-controls"><div><b>Z</b><button disabled><ArrowUp /></button><button disabled><ArrowDown /></button></div><div><b>C1</b><button disabled>↶</button><button disabled>↷</button></div><div v-if="(machineStatus?.heads?.[0]?.nozzleCount ?? machineStructure.headCount * machineStructure.nozzlesPerHead) > 1"><b>C2</b><button disabled>↶</button><button disabled>↷</button></div></div></div>
          <div class="jog-options"><label>点动步长<select disabled><option>0.1 mm</option></select></label><label>移动模式<select disabled><option>步进移动</option></select></label></div>
          <div class="machine-actions"><button disabled class="secondary-action"><Activity :size="15" />全部归零</button><button disabled class="secondary-action"><Wifi :size="15" />回机械原点</button><button disabled class="emergency-action"><AlertOctagon :size="15" />紧急停止</button></div>
          <p class="safety-note"><ShieldCheck :size="14" />运动命令仍由 OpenPnP 原有 Java 控制核心执行；新版控制接口尚未开放。</p>
        </div>
        <div class="device-status-card"><div class="section-heading"><strong>机器状态</strong><span class="muted-label">{{ apiConnected ? '实时状态' : '等待连接' }}</span></div>
          <div class="device-row"><span>控制器</span><b :class="{ good: apiConnected }">{{ apiConnected ? '已连接' : '未连接' }}</b></div>
          <div class="device-row"><span>运动使能</span><b>{{ machineStatus?.enabled ? '已使能' : '未使能' }}</b></div>
          <div class="device-row"><span>归位状态</span><b>{{ machineStatus?.homed ? '已归位' : '未归位' }}</b></div>
          <div class="device-row"><span>任务状态</span><b>{{ machineStatus?.busy ? '执行中' : '空闲' }}</b></div>
          <div class="device-row"><span>运动轴 / 机头</span><b>{{ machineStatus?.axes?.length ?? 0 }} / {{ machineStatus?.heads?.length ?? 0 }}</b></div>
        </div>
      </section>

      <div class="panel-resizer" role="separator" aria-label="调整操作面板宽度" title="拖动调整操作面板宽度" @pointerdown="startResize">
        <GripVertical :size="14" />
      </div>

      <section class="configuration-panel panel">
        <nav class="category-bar" aria-label="功能模块">
          <button v-for="category in categories" :key="category.id" :class="{ active: activeCategory === category.id }" @click="selectCategory(category.id)">
            <component :is="category.icon" :size="21" /><span>{{ category.title }}</span>
            <small v-if="category.mode === 'legacy'">原版</small>
          </button>
        </nav>

        <template v-if="activeCategory === 'machine'">
          <div class="config-body">
            <aside class="config-sidebar"><div class="sidebar-caption">机器配置导航</div><button v-for="(stage,index) in stages" :key="stage.title" class="stage-nav-item" :class="{ active: activeStage === index }" @click="selectStage(index)"><component :is="stage.icon" :size="17" /><span>{{ stage.title }}</span><Check v-if="index === 0" :size="14" class="stage-check" /></button><div class="sidebar-foot"><span>配置流程</span><b>{{ activeStage + 1 }} / 7</b><div class="progress-track"><i :style="{ width: ((activeStage + 1) / 7 * 100) + '%' }"></i></div></div></aside>
            <section class="config-content">
              <div class="content-heading"><div><div class="breadcrumb">机器配置 <span>/</span> {{ currentStage.title }}</div><h1>{{ currentStage.title }}</h1><p>{{ currentStage.description }}</p></div><span class="step-counter">{{ String(activeStage + 1).padStart(2, '0') }} / 07</span></div>
              <nav class="section-tabs" aria-label="当前设置项">
                <button v-for="(section,index) in currentStage.sections" :key="section" :class="{ selected: activeSection === index }" @click="scrollToSection(index)">{{ section }}</button>
              </nav>
              <div class="editor-area">
                <template v-if="activeStage === 0">
                  <div class="fluid-sections">
                  <section :ref="element => setSectionRef(0, element as Element | null)" class="form-section setting-section">
                    <div class="form-section-heading"><div><h3>机器结构类型</h3><p>选择机器的基础机械拓扑。</p></div><span>01</span></div>
                    <div class="machine-type-options">
                      <button class="machine-type-option" :class="{ chosen: selectedMachineType === '龙门式' }" @click="selectedMachineType = '龙门式'; machineStructure.topology = 'gantry'"><div class="machine-illustration gantry"></div><div><b>龙门式</b><small>X / Y 轴运动，适用于大多数贴片机</small></div><Check v-if="selectedMachineType === '龙门式'" /></button>
                      <button class="machine-type-option" :class="{ chosen: selectedMachineType === '其他结构' }" @click="selectedMachineType = '其他结构'; machineStructure.topology = 'custom'"><div class="machine-illustration custom"><Boxes :size="28" /></div><div><b>其他结构</b><small>按实际机械架构定义</small></div><Check v-if="selectedMachineType === '其他结构'" /></button>
                    </div>
                  </section>
                  <section :ref="element => setSectionRef(1, element as Element | null)" class="form-section setting-section">
                    <div class="form-section-heading"><div><h3>基础配置</h3><p>定义机器名称、机头和吸嘴组成。</p></div><span>02</span></div>
                    <div class="field-grid"><label>机器名称<input v-model="machineStructure.name" maxlength="80" /></label></div>
                    <div class="head-config-row"><label>机头数量<input v-model.number="machineStructure.headCount" type="number" min="1" max="8" /></label><label>机头结构<select v-model="machineStructure.headStructure"><option value="independent">独立吸嘴单元</option><option value="reciprocating">往返式吸嘴对</option><option value="rocker">翘板式吸嘴对</option></select></label><label>每个机头吸嘴数量<input :value="machineStructure.nozzlesPerHead" type="number" disabled title="由机头结构自动决定：独立吸嘴单元 1 个，往返式/翘板式吸嘴对 2 个" /></label></div>
                    <p class="head-structure-hint">{{ headStructureHint }}</p>
                    <div class="motion-config"><div class="subsection-label">运动学与步距换算</div><div class="field-grid"><label>运动学<select v-model="motionConfig.kinematics"><option value="cartesian">Cartesian 笛卡尔直角</option><option value="corexy">CoreXY 交叉同步带</option></select></label><label>X/Y 步进角<select v-model.number="motionConfig.xAngle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label><label>驱动细分<input v-model.number="motionConfig.xMicrosteps" type="number" min="1" /></label><label>同步带齿距<input v-model.number="motionConfig.xPitch" type="number" min="0.1" step="0.1" /></label><label>同步轮齿数<input v-model.number="motionConfig.xTeeth" type="number" min="1" /></label></div><div class="steps-summary"><span>X {{ stepsPerMm(motionConfig.xAngle, motionConfig.xMicrosteps, motionConfig.xPitch, motionConfig.xTeeth) }} steps/mm</span><span>Y {{ stepsPerMm(motionConfig.yAngle, motionConfig.yMicrosteps, motionConfig.yPitch, motionConfig.yTeeth) }} steps/mm</span><span>Z {{ zStepsPerMm() }} steps/mm</span></div></div>
                    <div class="structure-summary"><div><small>机器结构</small><b>{{ machineStructure.topology === 'gantry' ? '龙门式' : '自定义' }}</b></div><div><small>机头数量</small><b>{{ machineStructure.headCount }}</b></div><div><small>吸嘴总数</small><b>{{ machineStructure.headCount * machineStructure.nozzlesPerHead }}</b></div><div><small>需求运动轴</small><b>{{ requiredAxes.join(' / ') }}</b></div></div>
                    <div v-if="structureIssues.length" class="validation-list"><p v-for="issue in structureIssues" :key="issue.field">{{ issue.message }}</p></div><div v-else class="validation-ok"><Check :size="15" />机器结构基础参数通过本地校验</div>
                  </section>
                  <section v-if="false" class="form-section setting-section motor-settings-inline">
                    <div class="form-section-heading"><div><h3>Z 轴与吸嘴电机</h3><p>配置 Z 轴升降电机和每个吸嘴的旋转电机基础参数。</p></div><span>04</span></div>
                    <div class="motor-card"><h4>Z 轴升降电机</h4><div class="field-grid"><label>步进角<select v-model.number="motionConfig.zAngle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label><label>驱动细分<input v-model.number="motionConfig.zMicrosteps" type="number" min="1" /></label><template v-if="machineStructure.headStructure === 'rocker'"><label>凸轮半径（mm）<input v-model.number="motionConfig.zCamRadius" type="number" min="0.1" step="0.1" /></label></template><template v-else><label>丝杆导程（mm）<input v-model.number="motionConfig.zPitch" type="number" min="0.1" step="0.1" /></label><label>传动齿数<input v-model.number="motionConfig.zTeeth" type="number" min="1" /></label></template></div><span class="motor-result">{{ zStepsPerMm() }} steps/mm</span></div>
                    <div class="motor-card"><h4>吸嘴旋转电机 C1</h4><div class="field-grid"><label>步进角<select v-model.number="motionConfig.c1Angle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label><label>驱动细分<input v-model.number="motionConfig.c1Microsteps" type="number" min="1" /></label><label>减速比<input v-model.number="motionConfig.c1Pitch" type="number" min="0.1" step="0.1" /></label><label>输出齿数<input v-model.number="motionConfig.c1Teeth" type="number" min="1" /></label></div><span class="motor-result">{{ stepsPerMm(motionConfig.c1Angle, motionConfig.c1Microsteps, motionConfig.c1Pitch, motionConfig.c1Teeth) }} steps/degree</span></div>
                    <div v-if="machineStructure.headCount * machineStructure.nozzlesPerHead > 1" class="motor-card"><h4>吸嘴旋转电机 C2</h4><div class="field-grid"><label>步进角<select v-model.number="motionConfig.c2Angle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label><label>驱动细分<input v-model.number="motionConfig.c2Microsteps" type="number" min="1" /></label><label>减速比<input v-model.number="motionConfig.c2Pitch" type="number" min="0.1" step="0.1" /></label><label>输出齿数<input v-model.number="motionConfig.c2Teeth" type="number" min="1" /></label></div><span class="motor-result">{{ stepsPerMm(motionConfig.c2Angle, motionConfig.c2Microsteps, motionConfig.c2Pitch, motionConfig.c2Teeth) }} steps/degree</span></div>
                  </section>
                  <section class="form-section setting-section motor-settings-inline"><div class="form-section-heading"><div><h3>X / Y / Z / C1 电机参数</h3><p>在机器结构阶段直接填写各运动轴和吸嘴旋转电机参数。</p></div><span>04</span></div><div class="axis-settings-row"><div class="motor-card"><h4>X 轴电机</h4><div class="field-grid"><label>步进角<select v-model.number="motionConfig.xAngle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label><label>驱动细分<input v-model.number="motionConfig.xMicrosteps" type="number" min="1" /></label><label>同步带齿距<input v-model.number="motionConfig.xPitch" type="number" min="0.1" step="0.1" /></label><label>同步轮齿数<input v-model.number="motionConfig.xTeeth" type="number" min="1" /></label></div><span class="motor-result">{{ stepsPerMm(motionConfig.xAngle, motionConfig.xMicrosteps, motionConfig.xPitch, motionConfig.xTeeth) }} steps/mm</span></div><div class="motor-card"><h4>Y 轴电机</h4><div class="field-grid"><label>步进角<select v-model.number="motionConfig.yAngle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label><label>驱动细分<input v-model.number="motionConfig.yMicrosteps" type="number" min="1" /></label><label>同步带齿距<input v-model.number="motionConfig.yPitch" type="number" min="0.1" step="0.1" /></label><label>同步轮齿数<input v-model.number="motionConfig.yTeeth" type="number" min="1" /></label></div><span class="motor-result">{{ stepsPerMm(motionConfig.yAngle, motionConfig.yMicrosteps, motionConfig.yPitch, motionConfig.yTeeth) }} steps/mm</span></div><div v-if="machineStructure.headStructure === 'rocker'" class="head-structure-diagram diagram-above-motors">
                    <div class="head-structure-diagram-head"><strong>翘板式吸嘴对示意图</strong><span>摆臂 · 滚轮 · 凸轮结构</span></div>
                    <svg viewBox="0 0 520 340" role="img" aria-label="翘板式吸嘴对结构示意图">
                      <rect x="120" y="125" width="80" height="70" class="rocker-blue" />
                      <polygon points="120,195 200,195 187,220 133,220" class="rocker-red" />
                      <rect x="154" y="220" width="12" height="52" class="rocker-red" />
                      <rect x="290" y="125" width="80" height="70" class="rocker-blue" />
                      <polygon points="290,195 370,195 357,220 303,220" class="rocker-red" />
                      <rect x="324" y="220" width="12" height="52" class="rocker-red" />
                      <rect x="150" y="82" width="190" height="10" rx="5" class="rocker-blue" />
                      <circle cx="160" cy="87" r="18" class="rocker-red" />
                      <circle cx="330" cy="87" r="18" class="rocker-red" />
                      <circle cx="245" cy="85" r="9" class="rocker-blue" />
                      <circle cx="245" cy="85" r="3.5" class="rocker-hub-inner" />
                      <path d="M170,66 Q245,42 320,66" class="rocker-arc" />
                      <text x="245" y="38" class="rocker-label" text-anchor="middle">摆臂角度</text>
                      <line x1="160" y1="108" x2="245" y2="108" class="rocker-dim" />
                      <line x1="160" y1="102" x2="160" y2="114" class="rocker-dim" />
                      <line x1="245" y1="102" x2="245" y2="114" class="rocker-dim" />
                      <text x="202" y="122" class="rocker-label" text-anchor="middle">凸轮半径</text>
                      <line x1="358" y1="69" x2="358" y2="100" class="rocker-dim" />
                      <line x1="352" y1="69" x2="364" y2="69" class="rocker-dim" />
                      <line x1="352" y1="100" x2="364" y2="100" class="rocker-dim" />
                      <text x="368" y="89" class="rocker-label" text-anchor="start">滚轮半径</text>
                      <line x1="358" y1="108" x2="358" y2="145" class="rocker-dim" />
                      <line x1="352" y1="108" x2="364" y2="108" class="rocker-dim" />
                      <line x1="352" y1="145" x2="364" y2="145" class="rocker-dim" />
                      <text x="368" y="131" class="rocker-label" text-anchor="start">滚轮间距</text>
                    </svg>
                  </div><div class="motor-card"><h4>Z 轴升降电机</h4><div class="field-grid"><label>步进角<select v-model.number="motionConfig.zAngle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label><label>驱动细分<input v-model.number="motionConfig.zMicrosteps" type="number" min="1" /></label><template v-if="machineStructure.headStructure === 'rocker'"><label>凸轮半径（mm）<input v-model.number="motionConfig.zCamRadius" type="number" min="0.1" step="0.1" /></label></template><template v-else><label>丝杆导程（mm）<input v-model.number="motionConfig.zPitch" type="number" min="0.1" step="0.1" /></label><label>传动齿数<input v-model.number="motionConfig.zTeeth" type="number" min="1" /></label></template></div><span class="motor-result">{{ zStepsPerMm() }} steps/mm</span></div><div class="motor-card"><h4>吸嘴旋转电机 C1</h4><div class="field-grid"><label>步进角<select v-model.number="motionConfig.c1Angle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label><label>驱动细分<input v-model.number="motionConfig.c1Microsteps" type="number" min="1" /></label><label>减速比<input v-model.number="motionConfig.c1Pitch" type="number" min="0.1" step="0.1" /></label><label>输出齿数<input v-model.number="motionConfig.c1Teeth" type="number" min="1" /></label></div><span class="motor-result">{{ stepsPerMm(motionConfig.c1Angle, motionConfig.c1Microsteps, motionConfig.c1Pitch, motionConfig.c1Teeth) }} steps/degree</span></div></div></section>
                  <section class="form-section setting-section nozzle-motor-settings"><div class="form-section-heading"><div><h3>吸嘴电机配置</h3><p>吸嘴电机数量与每个机头的吸嘴数量自动对应。</p></div><span>{{ nozzleMotorIndexes.length }}</span></div><div class="axis-settings-row"><div v-for="index in nozzleMotorIndexes" :key="index" class="motor-card"><h4>吸嘴旋转电机 C{{ index }}</h4><div class="field-grid"><label>步进角<select v-model.number="nozzleMotor(index).angle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label><label>驱动细分<input v-model.number="nozzleMotor(index).microsteps" type="number" min="1" /></label><label>减速比<input v-model.number="nozzleMotor(index).ratio" type="number" min="0.1" step="0.1" /></label><label>输出齿数<input v-model.number="nozzleMotor(index).teeth" type="number" min="1" /></label></div><span class="motor-result">{{ stepsPerMm(nozzleMotor(index).angle, nozzleMotor(index).microsteps, nozzleMotor(index).ratio, nozzleMotor(index).teeth) }} steps/degree</span></div></div></section>
                  <section :ref="element => setSectionRef(2, element as Element | null)" class="form-section setting-section">
                    <div class="form-section-heading"><div><h3>相机分配</h3><p>加载时自动搜索相机设备；所选相机作为顶部/底部默认相机写入 machine.xml，未选择则不生成相机配置。</p></div><span>03</span></div>
                    <div class="camera-assignment"><label>顶部相机<select :value="machineStructure.topCameraId ?? ''" @change="assignTopCamera(($event.target as HTMLSelectElement).value)"><option value="">未选择</option><option v-for="device in cameraDevices" :key="'top'+device.id" :value="device.id">{{ device.name }}</option></select></label><span>{{ topCameraInfo ? '已配置' : '未分配' }}</span></div>
                    <div class="camera-assignment"><label>底部相机<select :value="machineStructure.bottomCameraId ?? ''" @change="assignBottomCamera(($event.target as HTMLSelectElement).value)"><option value="">未选择</option><option v-for="device in cameraDevices" :key="'bottom'+device.id" :value="device.id">{{ device.name }}</option></select></label><span>{{ bottomCameraInfo ? '已配置' : '未分配' }}</span></div>
                  </section>
                  <div class="info-banner"><ShieldCheck :size="17" /><div><b>机器结构是配置基础</b><p>工作区域尺寸放在后续坐标与位置阶段；主板资源按机器结构需求匹配，不反向改变机械结构。</p></div></div>
                  </div>
                </template>
                <template v-else-if="activeStage === 1">
                  <div class="fluid-sections">
                    <section :ref="element => setSectionRef(0, element as Element | null)" class="form-section setting-section">
                      <div class="form-section-heading"><div><h3>主板型号</h3><p>先确定控制器类型和主板型号，再分配运动轴资源。</p></div><span>01</span></div>
                      <div class="board-connect-row">
                        <label>主板型号<select v-model="mainboardConfig.boardType"><option v-for="(profile,key) in boardProfiles" :key="key" :value="key">{{ profile.name }}</option></select></label>
                        <label>运动方式<select v-model="motionConfig.kinematics"><option value="cartesian">Cartesian 笛卡尔直角</option><option value="corexy">CoreXY 交叉同步带</option></select></label>
                        <label>主板端口<select v-model="mainboardConfig.boardPort"><option value="auto">自动检测</option><option>COM3</option><option>COM4</option><option>/dev/ttyACM0</option><option>/dev/ttyUSB0</option></select></label>
                        <label>串口通信波特率<select v-model="mainboardConfig.baudRate"><option>115200</option><option>250000</option></select></label>
                        <button class="primary-action board-connect-action" :disabled="boardConnecting" @click="connectMainboard"><Link2 :size="15" />{{ boardConnecting ? '链接中…' : '链接' }}</button>
                      </div>
                      <div class="board-connect-log">
                        <div class="board-connect-log-head"><strong>链接反馈</strong><button v-if="boardLogs.length" class="log-clear" @click="clearBoardLogs">清空</button></div>
                        <div class="board-connect-log-body">
                          <p v-for="(entry, index) in boardLogs" :key="index" :class="entry.level"><time>{{ entry.time }}</time>{{ entry.message }}</p>
                          <p v-if="!boardLogs.length" class="log-empty">点击「链接」后在此显示连接反馈。</p>
                        </div>
                      </div>
                      <div class="board-config"><div class="board-config-head"><div><b>{{ currentBoardProfile.name }}</b><span class="board-badge">{{ currentBoardProfile.firmware }}</span></div><span>引脚命名：{{ currentBoardProfile.pinStyle }}</span></div><div class="board-specs"><div><small>MCU</small><b>{{ currentBoardProfile.mcu }}</b></div><div><small>步进驱动</small><b>{{ currentBoardProfile.drivers }}</b></div><div><small>限位输入</small><b>{{ currentBoardProfile.limits }}</b></div><div><small>MOS 输出</small><b>{{ currentBoardProfile.mos }}</b></div><div><small>推荐波特率</small><b>{{ currentBoardProfile.baud }}</b></div><div><small>驱动配置</small><b>{{ currentBoardProfile.driverName }}</b></div></div><p class="board-note">{{ currentBoardProfile.note }}</p></div>
                    </section>
                    <section :ref="element => setSectionRef(1, element as Element | null)" class="form-section setting-section">
                      <div class="form-section-heading"><div><h3>电机引脚配置</h3><p>按 X / Y / Z / C1 / C2 轴分配步进、方向和使能引脚；每个吸嘴对应独立 C 轴。</p></div><span>02</span></div>
                      <div class="pin-table"><div class="pin-table-head"><span>轴</span><span>Step</span><span>Dir</span><span>Enable</span></div><div v-for="row in [{axis:'X',step:'xStepPin',dir:'xDirPin',enable:'xEnablePin'},{axis:'Y',step:'yStepPin',dir:'yDirPin',enable:'yEnablePin'},{axis: zAxisCount > 1 ? 'Z1' : 'Z', step:'zStepPin', dir:'zDirPin', enable:'zEnablePin'},{axis:'C1',step:'c1StepPin',dir:'c1DirPin',enable:'c1EnablePin'},{axis:'C2',step:'c2StepPin',dir:'c2DirPin',enable:'c2EnablePin'}].filter(row => row.axis !== 'C2' || requiredAxes.includes('C2'))" :key="row.axis" class="pin-table-row"><b>{{ row.axis }}</b><input v-model="mainboardConfig[row.step as keyof typeof mainboardConfig]" /><input v-model="mainboardConfig[row.dir as keyof typeof mainboardConfig]" /><input v-model="mainboardConfig[row.enable as keyof typeof mainboardConfig]" /></div></div>
                      <p v-if="zAxisCount > 1" class="pin-hint">当前结构需要 {{ zAxisCount }} 个 Z 轴：gamma 引脚分配给 Z1，Z2 及以后需按扩展驱动口补充分配。</p>
                    </section>
                    <section :ref="element => setSectionRef(2, element as Element | null)" class="form-section setting-section">
                      <div class="form-section-heading"><div><h3>限位与归位</h3><p>为 X / Y / Z 分配高低限位输入，并设置归位方向。</p></div><span>03</span></div>
                      <div class="limit-diagram">
                        <div class="limit-diagram-head"><strong>机器与限位配置示意图</strong><span>归位方向：X {{ mainboardConfig.xHoming === 'max' ? '高点' : '低点' }} · Y {{ mainboardConfig.yHoming === 'max' ? '高点' : '低点' }} · Z {{ mainboardConfig.zHoming === 'max' ? '顶部' : '底部' }}</span></div>
                        <svg viewBox="0 0 720 320" role="img" aria-label="机架与 X、Y、Z 高低位示意图">
                          <defs>
                            <marker id="limitArrowLow" markerWidth="8" markerHeight="8" refX="8" refY="4" orient="auto-start-reverse"><path d="M0,0 L8,4 L0,8 z" fill="#2b7fff" /></marker>
                            <marker id="limitArrowHigh" markerWidth="8" markerHeight="8" refX="8" refY="4" orient="auto-start-reverse"><path d="M0,0 L8,4 L0,8 z" fill="#e08a00" /></marker>
                          </defs>
                          <polygon points="150,255 530,255 610,195 230,195" class="diagram-bed" />
                          <line x1="150" y1="255" x2="530" y2="255" class="diagram-frame" />
                          <line x1="530" y1="255" x2="610" y2="195" class="diagram-frame" />
                          <line x1="610" y1="195" x2="230" y2="195" class="diagram-frame" />
                          <line x1="230" y1="195" x2="150" y2="255" class="diagram-frame" />
                          <line x1="150" y1="255" x2="150" y2="105" class="diagram-frame" />
                          <line x1="530" y1="255" x2="530" y2="105" class="diagram-frame" />
                          <line x1="230" y1="195" x2="230" y2="45" class="diagram-frame" />
                          <line x1="610" y1="195" x2="610" y2="45" class="diagram-frame" />
                          <line x1="150" y1="105" x2="530" y2="105" class="diagram-beam" />
                          <line x1="230" y1="45" x2="610" y2="45" class="diagram-frame" />
                          <line x1="150" y1="105" x2="230" y2="45" class="diagram-frame" />
                          <line x1="530" y1="105" x2="610" y2="45" class="diagram-frame" />
                          <rect x="318" y="95" width="34" height="20" rx="3" class="diagram-carriage" />
                          <line x1="335" y1="115" x2="335" y2="150" class="diagram-beam" />
                          <circle cx="335" cy="154" r="4" class="diagram-nozzle" />
                          <line x1="165" y1="88" x2="515" y2="88" class="diagram-arrow" marker-start="url(#limitArrowLow)" marker-end="url(#limitArrowHigh)" />
                          <text x="340" y="78" class="diagram-axis" text-anchor="middle">X 轴</text>
                          <text x="152" y="126" class="diagram-label diagram-low" text-anchor="start">X 低点 (MIN)</text>
                          <text x="528" y="126" class="diagram-label diagram-high" text-anchor="end">X 高点 (MAX)</text>
                          <line x1="118" y1="250" x2="118" y2="112" class="diagram-arrow" marker-start="url(#limitArrowLow)" marker-end="url(#limitArrowHigh)" />
                          <text x="104" y="190" class="diagram-axis" text-anchor="middle" transform="rotate(-90 104 190)">Z 轴</text>
                          <text x="104" y="274" class="diagram-label diagram-low" text-anchor="end">Z 低点 (MIN)</text>
                          <text x="104" y="108" class="diagram-label diagram-high" text-anchor="end">Z 高点 (MAX)</text>
                          <line x1="542" y1="272" x2="650" y2="205" class="diagram-arrow" marker-start="url(#limitArrowLow)" marker-end="url(#limitArrowHigh)" />
                          <text x="600" y="236" class="diagram-axis" text-anchor="middle" transform="rotate(-32 600 236)">Y 轴</text>
                          <text x="520" y="294" class="diagram-label diagram-low" text-anchor="end">Y 低点 (MIN)</text>
                          <text x="706" y="180" class="diagram-label diagram-high" text-anchor="end">Y 高点 (MAX)</text>
                        </svg>
                      </div>
                      <div class="limit-grid">
                        <label>X 高限位<select v-model="mainboardConfig.xMaxPin"><option v-for="pin in limitPinOptions" :key="'xmax'+pin" :value="pin">{{ pin }}</option></select></label>
                        <label>X 低限位<select v-model="mainboardConfig.xMinPin"><option v-for="pin in limitPinOptions" :key="'xmin'+pin" :value="pin">{{ pin }}</option></select></label>
                        <label>X 归位方向<select v-model="mainboardConfig.xHoming"><option value="max">高点归位 (Max)</option><option value="min">低点归位 (Min)</option></select></label>
                        <label>Y 高限位<select v-model="mainboardConfig.yMaxPin"><option v-for="pin in limitPinOptions" :key="'ymax'+pin" :value="pin">{{ pin }}</option></select></label>
                        <label>Y 低限位<select v-model="mainboardConfig.yMinPin"><option v-for="pin in limitPinOptions" :key="'ymin'+pin" :value="pin">{{ pin }}</option></select></label>
                        <label>Y 归位方向<select v-model="mainboardConfig.yHoming"><option value="max">高点归位 (Max)</option><option value="min">低点归位 (Min)</option></select></label>
                        <label>Z 高限位<select v-model="mainboardConfig.zMaxPin"><option v-for="pin in limitPinOptions" :key="'zmax'+pin" :value="pin">{{ pin }}</option></select></label>
                        <label>Z 低限位<select v-model="mainboardConfig.zMinPin"><option v-for="pin in limitPinOptions" :key="'zmin'+pin" :value="pin">{{ pin }}</option></select></label>
                        <label>Z 归位方向<select v-model="mainboardConfig.zHoming"><option value="max">高点归位 (顶部)</option><option value="min">低点归位 (底部)</option></select></label>
                      </div>
                    </section>
                    <section :ref="element => setSectionRef(3, element as Element | null)" class="form-section setting-section">
                      <div class="form-section-heading"><div><h3>电磁阀与辅助设备</h3><p>配置补光灯、真空阀和扩展物理按键对应的输出通道，未启用的设备不写入配置。</p></div><span>04</span></div>
                      <div class="output-grid">
                        <label v-for="channel in outputChannels" :key="channel.key">{{ channel.title }}
                          <div class="pin-split" @click.stop>
                            <button type="button" class="pin-split-main" :class="{ active: outputActive[channel.key] }" :disabled="mainboardConfig[channel.key] === 'disabled' || !mosTestCommands[mainboardConfig[channel.key]] || outputTesting === channel.key" :title="mainboardConfig[channel.key] === 'disabled' ? '请先选择引脚' : !mosTestCommands[mainboardConfig[channel.key]] ? '该引脚没有可用的测试指令' : '点击发送测试开/关指令'" @click="toggleOutputTest(channel.key)">
                              <span class="pin-split-dot"></span>{{ outputOptionLabel(mainboardConfig[channel.key]) }}
                            </button>
                            <button type="button" class="pin-split-arrow" aria-label="选择引脚" @click="toggleOutputMenu(channel.key)">
                              <ChevronDown :size="14" />
                            </button>
                            <div v-if="openOutputMenu === channel.key" class="pin-menu">
                              <button v-for="option in outputPinOptions" :key="channel.key + option.value" type="button" class="pin-menu-item" :class="{ selected: mainboardConfig[channel.key] === option.value }" @click="selectOutput(channel.key, option.value)">
                                <span>{{ option.label }}</span><Check v-if="mainboardConfig[channel.key] === option.value" :size="13" />
                              </button>
                            </div>
                          </div>
                        </label>
                      </div>
                      <div class="device-grid">
                        <label>扩展物理按键 1 (G28 归零)<select v-model="mainboardConfig.auxButton1"><option v-for="option in auxButtonOptions" :key="'aux1'+option.value" :value="option.value">{{ option.label }}</option></select></label>
                        <label>扩展物理按键 2 (开关上灯)<select v-model="mainboardConfig.auxButton2"><option v-for="option in auxButtonOptions" :key="'aux2'+option.value" :value="option.value">{{ option.label }}</option></select></label>
                      </div>
                      <p v-if="outputTestStatus" class="output-test-status">{{ outputTestStatus }}</p>
                    </section>
                    <section :ref="element => setSectionRef(4, element as Element | null)" class="form-section setting-section">
                      <div class="form-section-heading"><div><h3>配置文件输出</h3><p>机器结构和主板配置共同生成固件配置与 OpenPnP 配置片段。</p></div><span>05</span></div>
                      <div class="export-panel"><div><b>{{ machineStructure.name || '新建贴片机' }}</b><p>输出内容：主板 config.txt、OpenPnP machine.xml；需求轴：{{ requiredAxes.join(' / ') }}</p></div><button class="primary-action" @click="downloadMainboardConfig"><Download :size="15" />生成配置文件</button><span v-if="exportStatus" class="export-status">{{ exportStatus }}</span></div>
                    </section>
                  </div>
                </template>
                <template v-else-if="activeStage === 2">
                  <div class="fluid-sections">
                    <section class="form-section setting-section">
                      <div class="form-section-heading"><div><h3>轴配置</h3><p>读取当前机器的轴配置，字段与原版 OpenPnP 轴配置向导一致。</p></div><span>{{ axes.length }}</span></div>
                      <div class="axis-config-layout">
                        <aside class="axis-config-list">
                          <button v-for="axis in axes" :key="axis.id" class="axis-config-item" :class="{ chosen: axis.id === selectedAxisId }" @click="selectedAxisId = axis.id">
                            <span class="axis-config-badge">{{ axis.type ?? '?' }}</span>
                            <span class="axis-config-name">{{ axis.name }}</span>
                            <small>{{ axis.pending ? '待应用' : axis.letter }}</small>
                          </button>
                          <p v-if="!axes.length" class="axis-config-empty">{{ axisLoadStatus || '等待 OpenPnP 机器数据…' }}</p>
                          <p v-else-if="axes.some(axis => axis.pending)" class="axis-config-empty">标记“待应用”的吸嘴轴会在应用配置并重启 OpenPnP 后生效。</p>
                        </aside>
                        <div v-if="selectedAxis" class="axis-config-editor">
                          <div class="motor-card">
                            <h4>属性</h4>
                            <div class="field-grid">
                              <label>类型<select v-model="selectedAxis.type"><option value="X">X</option><option value="Y">Y</option><option value="Z">Z</option><option value="Rotation">Rotation</option></select></label>
                              <label>命名<input v-model="selectedAxis.name" /></label>
                            </div>
                          </div>
                          <div class="motor-card">
                            <h4>主控设定</h4>
                            <div class="field-grid">
                              <label>驱动名称<select v-model="selectedAxis.driverId"><option v-if="selectedAxis.driverId" :value="selectedAxis.driverId">{{ selectedAxis.driverName || selectedAxis.driverId }}</option><option v-else value="">未分配</option><option v-for="driver in machineStatus?.drivers ?? []" :key="driver.id" :value="driver.id">{{ driver.name }}</option></select></label>
                              <label>轴字母<input v-model="selectedAxis.letter" /></label>
                              <label class="axis-checkbox"><span>线性轴 ↔ 旋转轴</span><input v-model="selectedAxis.invertLinearRotational" type="checkbox" /></label>
                              <label>原点坐标<input v-model.number="selectedAxis.homeCoordinate.value" type="number" step="0.001" /></label>
                              <label>分辨率 [{{ selectedAxis.units || 'Millimeters' }}]<input v-model.number="selectedAxis.resolution" type="number" step="0.0001" min="0.0001" /></label>
                              <label>步数 / 单位<input :value="selectedAxis.resolution > 0 ? Number((1 / selectedAxis.resolution).toFixed(4)) : 0" type="number" step="1" @change="updateStepsPerUnit(selectedAxis, ($event.target as HTMLInputElement).value)" /></label>
                            </div>
                          </div>
                          <div class="motor-card">
                            <h4>运动属性设置</h4>
                            <div class="axis-limit-grid">
                              <label>低-软限位<input v-model.number="selectedAxis.softLimitLow.value" type="number" step="0.001" /><span><input v-model="selectedAxis.softLimitLowEnabled" type="checkbox" />启用?</span></label>
                              <label>安全区-低限位<input v-model.number="selectedAxis.safeZoneLow.value" type="number" step="0.001" /><span><input v-model="selectedAxis.safeZoneLowEnabled" type="checkbox" />启用?</span></label>
                              <label>安全区-高限位<input v-model.number="selectedAxis.safeZoneHigh.value" type="number" step="0.001" /><span><input v-model="selectedAxis.safeZoneHighEnabled" type="checkbox" />启用?</span></label>
                              <label>高-软限位<input v-model.number="selectedAxis.softLimitHigh.value" type="number" step="0.001" /><span><input v-model="selectedAxis.softLimitHighEnabled" type="checkbox" />启用?</span></label>
                            </div>
                            <div class="field-grid">
                              <label>进给速率 Feed Rate [/s]<input v-model.number="selectedAxis.feedratePerSecond.value" type="number" step="0.1" /></label>
                              <label>进给速率 Feed Rate [/min]<input :value="feedRatePerMinute.toFixed(1)" type="number" readonly /></label>
                              <label>加速度 Acceleration [/s²]<input v-model.number="selectedAxis.accelerationPerSecond2.value" type="number" step="0.1" /></label>
                            </div>
                          </div>
                          <p v-if="!selectedAxis.controller" class="pin-hint">该轴为虚拟轴，仅支持原点坐标等基础属性。</p>
                        </div>
                      </div>
                    </section>
                  </div>
                </template>
                <template v-else>
                  <div class="legacy-stage-note"><div class="note-icon"><component :is="currentStage.icon" :size="27" /></div><h3>{{ currentSection }}</h3><p>{{ currentStage.description }}</p><span>该阶段当前保留原版 OpenPnP 配置入口；新版表单将在完成业务审计和数据适配后逐步替换。</span></div>
                </template>
              </div>
              <footer class="content-footer"><button class="secondary-action" :disabled="activeStage === 0" @click="selectStage(activeStage - 1)">上一步</button><div><span class="save-hint">{{ applyStatus || saveStatus || (structureIssues.length ? '请检查机器结构参数' : '保存后下次启动自动回填；应用会写入 OpenPnP 配置文件') }}</span><button class="secondary-action" @click="saveWorkbenchConfig">保存</button><button class="primary-action" :disabled="applying || structureIssues.length > 0" @click="applyWorkbenchConfig">{{ applying ? '应用中…' : '应用' }}</button></div></footer>
            </section>
          </div>
        </template>
        <template v-else>
          <section class="legacy-module-page">
            <div class="module-heading"><div><div class="breadcrumb">工作台 <span>/</span> {{ activeCategoryInfo.title }}</div><h1>{{ activeCategoryInfo.title }}</h1><p>{{ activeCategoryInfo.description }}</p></div><span class="legacy-badge">原版业务镜像</span></div>
            <div class="legacy-host-card">
              <div class="legacy-host-toolbar">
                <div><strong>原版页面实时镜像</strong><span>{{ apiConnected ? (legacyMirrorError ? '镜像加载失败' : '镜像已连接') : '等待设备服务' }}</span></div>
                <button class="primary-action" @click="openLegacyModulePage(activeCategoryInfo.id)"><ExternalLink :size="15" />接管操作</button>
              </div>
              <div class="legacy-host-view">
                <img v-if="legacyMirrorUrl" :src="legacyMirrorUrl" :alt="activeCategoryInfo.title + ' 原版页面'" @load="legacyMirrorError = false" @error="legacyMirrorError = true" />
                <div v-else class="legacy-host-placeholder">
                  <component :is="activeCategoryInfo.icon" :size="30" />
                  <strong>{{ apiConnected ? '正在加载原版页面镜像' : '等待 OpenPnP 设备服务连接' }}</strong>
                  <small>{{ apiError || '连接后显示原版业务页面' }}</small>
                </div>
              </div>
              <div class="legacy-host-note"><ShieldCheck :size="16" /><span>镜像只读，业务数据与操作仍由原版 OpenPnP 处理；需要编辑时点击「接管操作」切换到原版窗口。{{ legacyOpenStatus }}</span></div>
            </div>
          </section>
        </template>
      </section>
    </main>
  </div>
<section v-if="activeStage === 0" class="retrofit-motor-settings">
  <h3>Z 轴与吸嘴电机基础参数</h3>
  <div class="axis-settings-row">
    <div class="motor-card"><h4>X 轴电机</h4><div class="field-grid"><label>步进角<select v-model.number="motionConfig.xAngle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label><label>驱动细分<input v-model.number="motionConfig.xMicrosteps" type="number" min="1" /></label><label>同步带齿距<input v-model.number="motionConfig.xPitch" type="number" min="0.1" step="0.1" /></label><label>同步轮齿数<input v-model.number="motionConfig.xTeeth" type="number" min="1" /></label></div><span class="motor-result">{{ stepsPerMm(motionConfig.xAngle, motionConfig.xMicrosteps, motionConfig.xPitch, motionConfig.xTeeth) }} steps/mm</span></div>
    <div class="motor-card"><h4>Y 轴电机</h4><div class="field-grid"><label>步进角<select v-model.number="motionConfig.yAngle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label><label>驱动细分<input v-model.number="motionConfig.yMicrosteps" type="number" min="1" /></label><label>同步带齿距<input v-model.number="motionConfig.yPitch" type="number" min="0.1" step="0.1" /></label><label>同步轮齿数<input v-model.number="motionConfig.yTeeth" type="number" min="1" /></label></div><span class="motor-result">{{ stepsPerMm(motionConfig.yAngle, motionConfig.yMicrosteps, motionConfig.yPitch, motionConfig.yTeeth) }} steps/mm</span></div>
  </div>
  <div class="field-grid">
    <label>Z 轴步进角<select v-model.number="motionConfig.zAngle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label>
    <label>Z 轴驱动细分<input v-model.number="motionConfig.zMicrosteps" type="number" min="1" /></label>
    <template v-if="machineStructure.headStructure === 'rocker'">
      <label>Z 轴凸轮半径（mm）<input v-model.number="motionConfig.zCamRadius" type="number" min="0.1" step="0.1" /></label>
    </template>
    <template v-else>
      <label>Z 轴导程（mm）<input v-model.number="motionConfig.zPitch" type="number" min="0.1" step="0.1" /></label>
      <label>Z 轴传动齿数<input v-model.number="motionConfig.zTeeth" type="number" min="1" /></label>
    </template>
    <label>C1 步进角<select v-model.number="motionConfig.c1Angle"><option :value="1.8">1.8°（200 步）</option><option :value="0.9">0.9°（400 步）</option></select></label>
    <label>C1 驱动细分<input v-model.number="motionConfig.c1Microsteps" type="number" min="1" /></label>
    <label>C1 减速比<input v-model.number="motionConfig.c1Pitch" type="number" min="0.1" step="0.1" /></label>
    <label>C1 输出齿数<input v-model.number="motionConfig.c1Teeth" type="number" min="1" /></label>
  </div>
  <div class="steps-summary"><span>Z {{ zStepsPerMm() }} steps/mm</span><span>C1 {{ stepsPerMm(motionConfig.c1Angle, motionConfig.c1Microsteps, motionConfig.c1Pitch, motionConfig.c1Teeth) }} steps/degree</span></div>
</section>
</template>
<style>
.motion-config { display: none; }
.axis-config-layout { display: grid; grid-template-columns: 240px minmax(0, 1fr); gap: 14px; align-items: start; }
.axis-config-list { display: flex; flex-direction: column; gap: 6px; }
.axis-config-item { display: flex; align-items: center; gap: 8px; padding: 9px 10px; border: 1px solid #dbe5ef; border-radius: 7px; background: #fff; cursor: pointer; text-align: left; color: #34475b; font-size: 11px; }
.axis-config-item.chosen { border-color: #0a6cff; background: #eef5ff; color: #0a5cd6; }
.axis-config-badge { display: inline-flex; align-items: center; justify-content: center; min-width: 24px; height: 22px; padding: 0 4px; border-radius: 5px; background: #e8f1fd; color: #0a6cff; font-size: 9px; font-weight: 600; }
.axis-config-name { flex: 1; }
.axis-config-item small { color: #7e8c9a; }
.axis-config-empty { margin: 0; font-size: 10px; color: #7e8c9a; }
.axis-config-editor { display: flex; flex-direction: column; gap: 12px; }
.axis-config-editor .motor-card { padding: 13px; border: 1px solid #dbe5ef; border-radius: 8px; background: #f8fafc; }
.axis-config-editor .motor-card .field-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); margin-bottom: 0; }
.axis-limit-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; margin-bottom: 12px; }
.axis-limit-grid label { display: flex; align-items: center; gap: 8px; min-width: 0; font-size: 10px; color: #657487; }
.axis-limit-grid label input[type="number"] { flex: 1; min-width: 0; height: 34px; border: 1px solid var(--line); border-radius: 6px; padding: 0 8px; background: #fff; color: #344457; font-size: 11px; }
.axis-limit-grid label span { display: inline-flex; align-items: center; gap: 4px; white-space: nowrap; }
.axis-checkbox { flex-direction: row !important; align-items: center !important; gap: 8px; }
.axis-checkbox input { width: 14px; height: 14px; }
@media (max-width: 1100px) { .axis-config-layout { grid-template-columns: 1fr; } }
.axis-settings-row { display: grid !important; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; visibility: visible !important; }
.axis-settings-row .motor-card { display: block !important; visibility: visible !important; }
.axis-settings-row .motor-card { margin-top: 0; }
.motor-settings-inline .axis-settings-row > .motor-card:last-child { display: none !important; }
.retrofit-motor-settings .field-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.retrofit-motor-settings { display: none; }
.retrofit-motor-settings h3 { margin: 0 0 14px; color: #34475b; font-size: 14px; }
.axis-settings-row .motor-card, .retrofit-motor-settings > .motor-card { padding: 13px; border: 1px solid #dbe5ef; border-radius: 8px; background: #f8fafc; }
.motor-card h4 { margin: 0 0 10px; color: #34475b; font-size: 11px; }
.motor-card .field-grid { grid-template-columns: repeat(4, minmax(0, 1fr)); margin-bottom: 9px; }
.motor-card .field-grid label:first-child { grid-column: auto; }
.motor-card select, .motor-card input { width: 100%; height: 39px; box-sizing: border-box; border: 1px solid var(--line); border-radius: 6px; padding: 0 11px; background: #fff; color: #344457; font-size: 11px; }
.motor-result { display: inline-block; padding: 6px 8px; border-radius: 5px; background: #edf7f1; color: #13834f; font-size: 9px; }
</style>
