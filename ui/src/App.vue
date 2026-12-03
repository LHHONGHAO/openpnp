<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { openPnpApi, type CameraInfo, type MachineStatus } from './api/openpnp'
import { defaultMachineStructure, deriveRequiredAxes, validateMachineStructure } from './domain/machine-structure'
import {
  Activity, AlertOctagon, ArrowDown, ArrowLeft, ArrowRight, ArrowUp,
  Camera, Check, ChevronDown, CircleHelp, Cpu, Gauge, Layers3, Monitor,
  Move, Package, Save, Settings2, ShieldCheck, SlidersHorizontal,
  Video, Wifi, Wrench
} from 'lucide-vue-next'

type Stage = {
  title: string
  description: string
  icon: typeof Layers3
  sections: string[]
}

const stages: Stage[] = [
  {
    title: '机器结构',
    description: '定义机器组成、机械部件和运动从属关系。本阶段不填写实际坐标。',
    icon: Layers3,
    sections: ['机器基础信息', '机械组成', '运动机构', '机头与吸嘴布局', '相机安装位置', '机械运动关系']
  },
  {
    title: '主板与固件',
    description: '选择控制硬件，配置固件、驱动器、引脚和通信方式。',
    icon: Cpu,
    sections: ['主板型号', '固件信息', '驱动器配置', '引脚分配', '通信连接', '硬件能力检查']
  },
  {
    title: '运动轴配置',
    description: '根据机器结构生成轴，并配置电机和运动参数。',
    icon: Move,
    sections: ['轴列表', '电机参数', '细分与传动', '运动参数', '行程与限位', '轴与机构关联']
  },
  {
    title: '坐标与位置',
    description: '主板和轴配置完成后，设置机器原点、归位位置和工作区域。',
    icon: Gauge,
    sections: ['机器原点', '归位位置', '工作区域', '机头位置', '吸嘴位置', '坐标关系']
  },
  {
    title: '相机与标定',
    description: '配置相机采集参数，建立图像、机器和吸嘴之间的坐标关系。',
    icon: Camera,
    sections: ['相机设备', '图像参数', '图像预览', '毫米/像素标定', '相机位置标定', '相机与吸嘴偏移']
  },
  {
    title: '外围设备',
    description: '配置飞达、吸嘴、真空、气阀和照明等外围设备。',
    icon: Wrench,
    sections: ['飞达设备', '吸嘴设备', '真空系统', '气阀与照明', '设备接口', '功能测试']
  },
  {
    title: '验证与发布',
    description: '检查结构、硬件、运动、坐标和标定配置，保存可追溯版本。',
    icon: ShieldCheck,
    sections: ['完整性检查', '硬件检查', '运动检查', '坐标检查', '配置备份', '发布记录']
  }
]

const activeStage = ref(0)
const activeSection = ref(0)
const selectedMachineType = ref('龙门式')
const machineStructure = reactive({ ...defaultMachineStructure })
const structureIssues = computed(() => validateMachineStructure(machineStructure))
const requiredAxes = computed(() => deriveRequiredAxes(machineStructure))
const structureValid = computed(() => structureIssues.value.length === 0)
const selectedCamera = ref('')
const machineStatus = ref<MachineStatus | null>(null)
const cameras = ref<CameraInfo[]>([])
const apiConnected = ref(false)
const apiError = ref('')
const frameTick = ref(Date.now())
let refreshTimer: number | undefined
const selectedCameraInfo = computed(() => cameras.value.find(camera => camera.id === selectedCamera.value) ?? null)
const topCameraInfo = computed(() => cameras.value.find(camera => camera.id === machineStructure.topCameraId) ?? null)
const bottomCameraInfo = computed(() => cameras.value.find(camera => camera.id === machineStructure.bottomCameraId) ?? null)
function assignTopCamera(cameraId: string) {
  machineStructure.topCameraId = cameraId || null
  if (cameraId) selectedCamera.value = cameraId
}
function assignBottomCamera(cameraId: string) {
  machineStructure.bottomCameraId = cameraId || null
  if (cameraId) selectedCamera.value = cameraId
}
const cameraFrameUrl = computed(() => selectedCameraInfo.value ? openPnpApi.frameUrl(selectedCameraInfo.value.id) + '?t=' + frameTick.value : '')
async function refreshMachineData() {
  try {
    const [status, cameraList] = await Promise.all([openPnpApi.status(), openPnpApi.cameras()])
    machineStatus.value = status
    cameras.value = cameraList
    if (!selectedCamera.value && cameraList.length) selectedCamera.value = cameraList[0].id
    if (selectedCamera.value && !cameraList.some(camera => camera.id === selectedCamera.value)) selectedCamera.value = cameraList[0]?.id ?? ''
    apiConnected.value = true
    apiError.value = ''
    frameTick.value = Date.now()
  } catch (error) {
    apiConnected.value = false
    apiError.value = error instanceof Error ? error.message : '本地服务不可用'
  }
}
onMounted(() => {
  void refreshMachineData()
  refreshTimer = window.setInterval(() => void refreshMachineData(), 2500)
})
onUnmounted(() => { if (refreshTimer !== undefined) window.clearInterval(refreshTimer) })
const isWorkPanelCollapsed = ref(false)

const currentStage = computed(() => stages[activeStage.value])
const currentSection = computed(() => currentStage.value.sections[activeSection.value] ?? currentStage.value.sections[0])

function selectStage(index: number) {
  activeStage.value = index
  activeSection.value = 0
}

function selectSection(index: number) {
  activeSection.value = index
}
</script>

<template>
  <div class="app-shell">
    <header class="topbar">
      <div class="brand">
        <div class="brand-mark"><Settings2 :size="21" /></div>
        <div>
          <div class="brand-name">OpenPnP</div>
          <div class="brand-caption">机器配置中心</div>
        </div>
      </div>
      <div class="topbar-right">
        <div class="connection-pill"><span class="status-dot" :class="{ muted: !apiConnected }" />{{ apiConnected ? (machineStatus?.enabled ? "控制器已启用" : "本地服务已连接") : "本地服务未连接" }}</div>
        <button class="icon-button" type="button" aria-label="帮助"><CircleHelp :size="18" /></button>
        <div class="avatar">OP</div>
      </div>
    </header>

    <main class="workspace" :class="{ 'work-panel-collapsed': isWorkPanelCollapsed }">
      <section class="work-panel panel">
        <div class="panel-heading">
          <div>
            <div class="eyebrow">MACHINE WORKSPACE</div>
            <h2>机器工作面板</h2>
            <p>实时画面、设备状态与机架操作</p>
          </div>
          <button class="icon-button" type="button" title="折叠工作面板" @click="isWorkPanelCollapsed = !isWorkPanelCollapsed">
            <SlidersHorizontal :size="17" />
          </button>
        </div>

        <template v-if="!isWorkPanelCollapsed">
          <div class="camera-card">
            <div class="camera-toolbar">
              <div class="camera-title"><Video :size="16" />相机画面</div>
              <span class="offline-label"><span class="status-dot muted" />等待连接</span>
            </div>
            <div class="camera-view">
              <img v-if="selectedCameraInfo && apiConnected" class="live-camera-image" :src="cameraFrameUrl" :alt="selectedCameraInfo.name" />
              <div v-else class="camera-grid"></div>
              <div class="camera-crosshair"><span></span><i></i></div>
              <div v-if="!selectedCameraInfo || !apiConnected" class="camera-placeholder">
                <div class="camera-placeholder-icon"><Camera :size="27" /></div>
                <strong>{{ apiConnected ? "未发现相机设备" : "等待本地 OpenPnP 服务" }}</strong>
                <span>{{ apiError || "启动 OpenPnP 桌面程序后，此处将显示相机图像" }}</span>
              </div>
              <div class="camera-view-footer"><span>LIVE PREVIEW</span><span>— × —</span></div>
            </div>
            <div class="camera-select-row">
              <label for="camera-select">图像来源</label>
              <select id="camera-select" v-model="selectedCamera">
                <option value="" disabled>选择相机</option>
                <option v-for="camera in cameras" :key="camera.id" :value="camera.id">{{ camera.name }} · {{ camera.looking || "方向未知" }}</option>
              </select>
              <span class="small-button">{{ selectedCameraInfo ? selectedCameraInfo.width + " × " + selectedCameraInfo.height : "无相机" }}</span>
            </div>
          </div>

          <div class="control-card">
            <div class="section-heading">
              <div><Move :size="16" /><strong>机架操作</strong></div>
              <span class="disabled-hint">连接后启用</span>
            </div>
            <div class="jog-layout">
              <div class="xy-pad">
                <button type="button" disabled aria-label="左上"><span></span></button>
                <button type="button" disabled aria-label="Y 正向"><ArrowUp :size="17" /></button>
                <button type="button" disabled aria-label="右上"><span></span></button>
                <button type="button" disabled aria-label="X 负向"><ArrowLeft :size="17" /></button>
                <button type="button" class="center-stop" disabled><span>停止</span></button>
                <button type="button" disabled aria-label="X 正向"><ArrowRight :size="17" /></button>
                <button type="button" disabled aria-label="左下"><span></span></button>
                <button type="button" disabled aria-label="Y 负向"><ArrowDown :size="17" /></button>
                <button type="button" disabled aria-label="右下"><span></span></button>
              </div>
              <div class="axis-controls">
                <div class="axis-control">
                  <span>Z 轴</span>
                  <div><button type="button" disabled><ArrowUp :size="15" /></button><button type="button" disabled><ArrowDown :size="15" /></button></div>
                </div>
                <div class="axis-control">
                  <span>C 轴</span>
                  <div><button type="button" disabled>↶</button><button type="button" disabled>↷</button></div>
                </div>
              </div>
            </div>
            <div class="jog-options">
              <label>点动距离<select disabled><option>1.00 mm</option></select></label>
              <label>运动速度<select disabled><option>低速</option></select></label>
            </div>
            <div class="machine-actions">
              <button type="button" class="secondary-action" disabled><Activity :size="15" />全部归位</button>
              <button type="button" class="emergency-action" disabled><AlertOctagon :size="15" />紧急停止</button>
            </div>
            <p class="safety-note"><ShieldCheck :size="14" />未连接真实控制服务，所有运动控制均已禁用。</p>
          </div>

          <div class="device-status-card">
            <div class="section-heading"><div><Wifi :size="16" /><strong>设备状态</strong></div><span class="status-text">{{ apiConnected ? "实时读取" : "待连接" }}</span></div>
            <div class="device-row"><span>机器状态</span><span class="status-tag" :class="{ pending: !machineStatus?.enabled }">{{ machineStatus?.enabled ? "已启用" : "未启用" }}</span></div>
            <div class="device-row"><span>归位状态</span><span class="status-tag" :class="{ pending: !machineStatus?.homed }">{{ machineStatus?.homed ? "已归位" : "未归位" }}</span></div>
            <div class="device-row"><span>运动任务</span><span class="status-tag" :class="{ pending: machineStatus?.busy }">{{ machineStatus?.busy ? "执行中" : "空闲" }}</span></div>
            <div class="device-row"><span>运动轴 / 机头</span><span class="status-tag pending">{{ machineStatus?.axes?.length ?? 0 }} / {{ machineStatus?.heads?.length ?? 0 }}</span></div>
            <div class="device-row"><span>相机设备</span><span class="status-tag pending">{{ cameras.length }} 台</span></div>
          </div>
        </template>
        <div v-else class="collapsed-panel">
          <Monitor :size="20" />
          <span>工作面板已折叠</span>
        </div>
      </section>

      <section class="config-panel panel">
        <div class="config-header">
          <div>
            <div class="eyebrow">CONFIGURATION</div>
            <h1>配置面板</h1>
          </div>
          <div class="config-header-actions">
            <span class="draft-tag">未保存</span>
            <button class="secondary-action save-button" type="button" disabled><Save :size="15" />保存配置</button>
          </div>
        </div>

        <div class="config-body">
          <aside class="config-sidebar">
            <div class="sidebar-title">配置导航</div>
            <nav aria-label="机器配置阶段">
              <button
                v-for="(stage, index) in stages"
                :key="stage.title"
                type="button"
                class="stage-nav-item"
                :class="{ active: activeStage === index }"
                @click="selectStage(index)"
              >
                <component :is="stage.icon" :size="17" />
                <span>{{ stage.title }}</span>
                <Check v-if="index < activeStage" class="completed-icon" :size="14" />
              </button>
            </nav>
            <div class="sidebar-progress">
              <div class="progress-label"><span>配置进度</span><strong>{{ activeStage + 1 }}/7</strong></div>
              <div class="progress-track"><span :style="{ width: ((activeStage + 1) / 7 * 100) + '%' }"></span></div>
              <p>按机器配置依赖顺序逐步完成</p>
            </div>
          </aside>

          <section class="config-content">
            <div class="content-heading">
              <div>
                <div class="breadcrumb">机器配置 <span>/</span> {{ currentStage.title }}</div>
                <h2>{{ currentStage.title }}</h2>
                <p>{{ currentStage.description }}</p>
              </div>
              <div class="step-counter">阶段 {{ String(activeStage + 1).padStart(2, '0') }} <span>/ 07</span></div>
            </div>

            <div class="section-tabs" role="tablist" aria-label="当前阶段配置项">
              <button
                v-for="(section, index) in currentStage.sections"
                :key="section"
                type="button"
                role="tab"
                :aria-selected="activeSection === index"
                :class="{ selected: activeSection === index }"
                @click="selectSection(index)"
              >{{ section }}</button>
            </div>

            <div class="editor-area">
              <template v-if="activeStage === 0 && activeSection === 0">
                <div class="form-section">
                  <div class="form-section-heading">
                    <div><h3>机器基础信息</h3><p>先确定机器总体类型，再逐步描述机械组成。</p></div>
                    <span class="section-index">01</span>
                  </div>
                  <label class="field-label" for="machine-type">机器类型</label>
                  <div class="machine-type-options">
                    <button type="button" class="machine-type-option" :class="{ chosen: selectedMachineType === '龙门式' }" @click="selectedMachineType = '龙门式'; machineStructure.topology = 'gantry'">
                      <div class="machine-illustration gantry-illustration"><span class="gantry-top"></span><span class="gantry-left"></span><span class="gantry-right"></span><span class="gantry-head"></span><span class="gantry-bed"></span></div>
                      <div><strong>龙门式</strong><small>横梁与机头按轴系移动</small></div>
                      <span v-if="selectedMachineType === '龙门式'" class="choice-check"><Check :size="13" /></span>
                    </button>
                    <button type="button" class="machine-type-option" :class="{ chosen: selectedMachineType === '其他结构' }" @click="selectedMachineType = '其他结构'; machineStructure.topology = 'custom'">
                      <div class="machine-illustration custom-illustration"><Layers3 :size="30" /></div>
                      <div><strong>其他结构</strong><small>按实际机械架构定义</small></div>
                      <span v-if="selectedMachineType === '其他结构'" class="choice-check"><Check :size="13" /></span>
                    </button>
                  </div>
                </div>

                <div class="form-section">
                  <div class="form-section-heading"><div><h3>机械组成</h3><p>机器结构是后续主板资源分配、轴生成和坐标标定的唯一基础；此处选择的相机将直接切换左侧实时画面。</p></div><span class="section-index">02</span></div>
                  <div class="structure-form-grid">
                    <label class="structure-field structure-field-wide">机器名称
                      <input v-model="machineStructure.name" type="text" maxlength="80" placeholder="例如：桌面型贴片机" />
                    </label>
                    <label class="structure-field">机头数量
                      <input v-model.number="machineStructure.headCount" type="number" min="1" max="8" step="1" />
                    </label>
                    <label class="structure-field">每个机头吸嘴数量
                      <input v-model.number="machineStructure.nozzlesPerHead" type="number" min="1" max="16" step="1" />
                    </label>
                    <label class="structure-field">顶部相机
                      <select :value="machineStructure.topCameraId ?? ''" @change="assignTopCamera(($event.target as HTMLSelectElement).value)">
                        <option value="">未选择</option>
                        <option v-for="camera in cameras" :key="'top-' + camera.id" :value="camera.id">{{ camera.name }} · {{ camera.looking || '方向未知' }}</option>
                      </select>
                    </label>
                    <label class="structure-field">底部相机
                      <select :value="machineStructure.bottomCameraId ?? ''" @change="assignBottomCamera(($event.target as HTMLSelectElement).value)">
                        <option value="">未选择</option>
                        <option v-for="camera in cameras" :key="'bottom-' + camera.id" :value="camera.id">{{ camera.name }} · {{ camera.looking || '方向未知' }}</option>
                      </select>
                    </label>
                  </div>
                  <div class="structure-summary">
                    <div><span>结构识别</span><strong>{{ machineStructure.topology === 'gantry' ? '龙门式' : '自定义结构' }}</strong></div>
                    <div><span>机头 / 吸嘴</span><strong>{{ machineStructure.headCount }} / {{ machineStructure.headCount * machineStructure.nozzlesPerHead }}</strong></div>
                    <div><span>顶部 / 底部相机</span><strong>{{ topCameraInfo?.name ?? '未选择' }} / {{ bottomCameraInfo?.name ?? '未选择' }}</strong></div>
                    <div><span>待分配运动轴</span><strong>{{ requiredAxes.join(' / ') }}</strong></div>
                  </div>
                  <div v-if="structureIssues.length" class="validation-list">
                    <div v-for="issue in structureIssues" :key="issue.field" class="validation-error">{{ issue.message }}</div>
                  </div>
                  <div v-else class="validation-ok"><Check :size="15" />机器结构基础参数通过本地校验</div>
                </div>

                <div class="info-banner"><ShieldCheck :size="17" /><div><strong>本阶段只定义机械结构</strong><span>机器原点、实际轴位置、行程和相机偏移将在主板与运动轴配置完成后设置。</span></div></div>
              </template>

              <template v-else>
                <div class="placeholder-editor">
                  <div class="placeholder-icon"><component :is="currentStage.icon" :size="25" /></div>
                  <h3>{{ currentSection }}</h3>
                  <p>此配置区域已按既定流程预留。后续将基于 OpenPnP Java 核心能力逐项接入真实配置数据。</p>
                  <div class="placeholder-note"><CircleHelp :size="15" />当前阶段为界面骨架，尚未连接设备 API。</div>
                </div>
              </template>
            </div>

            <div class="content-footer">
              <button type="button" class="secondary-action" :disabled="activeStage === 0" @click="selectStage(activeStage - 1)">上一步</button>
              <div class="footer-right">
                <span class="save-hint">{{ structureValid ? '机器结构草稿 · 尚未写入 OpenPnP 配置' : '请先修正机器结构参数' }}</span>
                <button type="button" class="primary-action" :disabled="activeStage === 6" @click="selectStage(activeStage + 1)">下一阶段 <ArrowRight :size="15" /></button>
              </div>
            </div>
          </section>
        </div>
      </section>
    </main>
  </div>
</template>
