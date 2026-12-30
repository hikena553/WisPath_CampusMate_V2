<template>
  <div class="hunter-panel" :class="{ 'is-mobile': isMobile }">
    <!-- ── Hero ── -->
    <div class="hp-hero">
      <div class="hp-hero-main">
        <span class="hp-hero-badge">BossHunter 模式 · 安全智能投递</span>
        <h3>一键求职工作台</h3>
        <p>采集岗位 → 两阶段评分 → 人工确认 → 个性化招呼语 → 按安全节奏逐条投递；把重复操作交给系统，把最终决定留给你。</p>
        <div class="hp-hero-tags">
          <span><el-icon><Lock /></el-icon>人工确认后才发送</span>
          <span><el-icon><Timer /></el-icon>投递速度可调</span>
          <span><el-icon><Check /></el-icon>硬性安全下限</span>
        </div>
      </div>
      <div class="hp-hero-quota">
        <div class="hp-quota-num">
          <b>{{ quota.delivered_today }}</b>
          <i>/ {{ quota.daily_cap }}</i>
        </div>
        <span>今日已投递</span>
        <small>剩余安全额度 {{ quota.remaining }} 条</small>
      </div>
    </div>

    <!-- ── 流程条 ── -->
    <div class="hp-steps">
      <div v-for="(s, i) in steps" :key="s.title" class="hp-step" :class="{ on: s.on, done: s.done }">
        <i>{{ s.done ? '✓' : i + 1 }}</i>
        <div>
          <b>{{ s.title }}</b>
          <span>{{ s.sub }}</span>
        </div>
      </div>
    </div>

    <!-- ── 进行中任务控制台 ── -->
    <section v-if="activeTask" class="hp-task" :class="`is-${activeTask.status}`">
      <div class="hp-task-head">
        <div class="hp-task-title">
          <span class="hp-live-dot" :class="{ paused: activeTask.status === 'paused' }" />
          <b>{{ activeTask.status === 'running' ? '投递进行中' : '任务已暂停' }}</b>
          <span class="hp-task-id">#{{ activeTask.id }}</span>
          <span v-if="activeTask.keyword || activeTask.city" class="hp-task-kw">
            {{ [activeTask.keyword, activeTask.city].filter(Boolean).join(' · ') }}
          </span>
        </div>
        <div class="hp-task-ops">
          <template v-if="activeTask.status === 'running'">
            <button type="button" class="hp-op" :disabled="!!busy" @click="handlePause">
              <el-icon><VideoPause /></el-icon>暂停
            </button>
            <button type="button" class="hp-op is-warn" :disabled="!!busy" @click="handleRiskPause">
              <el-icon><Warning /></el-icon>风控暂停
            </button>
          </template>
          <button v-else type="button" class="hp-op is-primary" :disabled="!!busy" @click="handleResume">
            <el-icon><VideoPlay /></el-icon>继续投递
          </button>
          <button type="button" class="hp-op is-danger" :disabled="!!busy" @click="handleStop">
            <el-icon><CircleClose /></el-icon>终止
          </button>
        </div>
      </div>

      <div class="hp-progress">
        <div class="hp-progress-bar" :style="{ width: progressPct + '%' }" />
      </div>

      <div class="hp-task-stats">
        <div><span>已投递</span><b class="is-ok">{{ activeTask.delivered_count }}</b></div>
        <div><span>目标</span><b>{{ activeTask.target_count }}</b></div>
        <div><span>失败</span><b :class="{ 'is-bad': activeTask.failed_count > 0 }">{{ activeTask.failed_count }}</b></div>
        <div><span>待投递</span><b>{{ remainingCount }}</b></div>
      </div>

      <div class="hp-task-meta">
        <span v-if="activeTask.status === 'running'" class="hp-countdown">
          下一条将在 <b>{{ countdownSec }}</b> 秒后执行
        </span>
        <span v-else class="hp-countdown is-paused">已暂停，点击「继续投递」恢复</span>
        <span>节奏「{{ paceLabel(activeTask.speed_preset) }}」· 每条 {{ activeTask.interval_min_sec }}–{{ activeTask.interval_max_sec }} 秒 · 每 {{ activeTask.round_size }} 条休息 {{ activeTask.round_gap_sec }} 秒 · 窗口 {{ activeTask.time_start }}–{{ activeTask.time_end }}</span>
      </div>

      <div v-if="activeTask.last_error" class="hp-task-error">
        <el-icon><Warning /></el-icon>
        <span>{{ activeTask.last_error }}</span>
      </div>

      <div class="hp-pace-switch">
        <span class="hp-pace-label"><el-icon><Timer /></el-icon>运行中调节速度</span>
        <button
          v-for="p in presets"
          :key="p.preset"
          type="button"
          class="hp-pace-chip"
          :class="{ on: activeTask.speed_preset === p.preset }"
          :disabled="savingPace"
          @click="handleQuickPace(p)"
        >
          {{ p.label }} · {{ p.interval_min_sec }}–{{ p.interval_max_sec }}s
        </button>
        <span class="hp-pace-hint">新节奏将在下一条生效</span>
      </div>

      <div v-if="nextTaskItem" class="hp-next-item">
        <span class="hp-next-label">下一条</span>
        <b>{{ nextTaskItem.job_title }}</b>
        <span v-if="nextTaskItem.company">{{ nextTaskItem.company }}</span>
        <span class="hp-next-score">{{ nextTaskItem.match_score }} 分</span>
      </div>
    </section>

    <!-- ── 最近一次已结束任务摘要 ── -->
    <section v-if="finishedTask" class="hp-done-card">
      <div class="hp-done-main">
        <span class="hp-done-icon" :class="{ stopped: finishedTask.status === 'stopped' }">
          <el-icon><Check v-if="finishedTask.status === 'completed'" /><CircleClose v-else /></el-icon>
        </span>
        <div>
          <b>{{ finishedTask.status === 'completed' ? '上一次投递任务已完成' : '上一次投递任务已终止' }}</b>
          <p>
            共 {{ finishedTask.total_count }} 条 · 已投递 {{ finishedTask.delivered_count }} 条
            <template v-if="finishedTask.failed_count"> · 失败 {{ finishedTask.failed_count }} 条</template>
            <template v-if="finishedTask.finished_at"> · {{ formatTime(finishedTask.finished_at) }}</template>
          </p>
        </div>
      </div>
      <div class="hp-done-ops">
        <button type="button" class="hp-link-btn" @click="tabToApplications">查看我的投递 →</button>
        <button type="button" class="hp-link-btn is-muted" @click="dismissFinished">知道了</button>
      </div>
    </section>

    <!-- ── 一键求职配置 ── -->
    <section class="hp-card hp-config">
      <div class="hp-card-head">
        <div>
          <h4>一键求职</h4>
          <p>填写意向后自动采集匹配岗位、完成两阶段评分并生成安全投递清单，确认后按所选速度投递</p>
        </div>
        <button type="button" class="hp-ghost-btn" @click="showAdvanced = !showAdvanced">
          <el-icon><Timer /></el-icon>{{ showAdvanced ? '收起高级安全参数' : '高级安全参数' }}
        </button>
      </div>

      <div class="hp-form-grid">
        <label class="hp-field">
          <span>使用简历</span>
          <el-select v-model="form.resume_filename" clearable placeholder="选择简历（可选）" class="hp-full">
            <el-option
              v-for="r in resumes"
              :key="r.id"
              :label="r.is_current ? `${r.filename}（当前）` : r.filename"
              :value="r.filename"
            />
          </el-select>
        </label>
        <label class="hp-field">
          <span>求职关键词</span>
          <el-input v-model="form.keyword" clearable placeholder="如：Java / 前端 / 数据分析" @keyup.enter="handlePreview" />
        </label>
        <label class="hp-field">
          <span>意向城市</span>
          <el-input v-model="form.city" clearable placeholder="如：成都（可选）" @keyup.enter="handlePreview" />
        </label>
        <label class="hp-field">
          <span>目标平台</span>
          <el-select v-model="form.platform_id" clearable placeholder="不限平台（按信息来源）" class="hp-full">
            <el-option v-for="p in platforms" :key="p.id" :label="p.name" :value="p.id" />
          </el-select>
        </label>
        <label class="hp-field hp-field-target">
          <span>目标数量</span>
          <el-input-number
            v-model="form.target_count"
            :min="1"
            :max="bounds.max_target_count"
            controls-position="right"
            class="hp-full"
          />
        </label>
      </div>

      <div class="hp-speed-block">
        <div class="hp-speed-head">
          <b>投递速度</b>
          <span>越慢越安全；低于安全下限的数值会被服务端拒绝</span>
        </div>
        <div class="hp-speed-presets">
          <button
            v-for="p in presets"
            :key="p.preset"
            type="button"
            class="hp-speed-btn"
            :class="{ on: form.speed_preset === p.preset }"
            @click="applyPreset(p)"
          >
            <div class="hp-speed-top">
              <b>{{ p.label }}</b>
              <span>{{ p.interval_min_sec }}–{{ p.interval_max_sec }} 秒/条</span>
            </div>
            <small>{{ p.desc }}</small>
            <em>每 {{ p.round_size }} 条休息 {{ p.round_gap_sec }} 秒 · 日上限 {{ p.daily_limit }}</em>
          </button>
          <button
            type="button"
            class="hp-speed-btn is-custom"
            :class="{ on: form.speed_preset === 'custom' }"
            @click="showAdvanced = true"
          >
            <div class="hp-speed-top">
              <b>自定义</b>
              <span>{{ form.interval_min_sec }}–{{ form.interval_max_sec }} 秒/条</span>
            </div>
            <small>展开「高级安全参数」精细调节间隔、分轮与每日上限</small>
            <em>当前：每 {{ form.round_size }} 条休息 {{ form.round_gap_sec }} 秒 · 日上限 {{ form.daily_limit }}</em>
          </button>
        </div>
        <p class="hp-speed-summary">
          当前节奏：每条 <b>{{ form.interval_min_sec }}–{{ form.interval_max_sec }}</b> 秒
          · 每 <b>{{ form.round_size }}</b> 条休息 <b>{{ form.round_gap_sec }}</b> 秒
          · 每日上限 <b>{{ form.daily_limit }}</b> 条 · 时间窗口 <b>{{ form.time_start }}–{{ form.time_end }}</b>
          <template v-if="form.browse_before_send"> · 发送前随机浏览</template>
        </p>

        <div v-if="showAdvanced" class="hp-adv">
          <div class="hp-adv-grid">
            <label class="hp-field">
              <span>最短间隔（秒，≥ {{ bounds.min_interval_sec }}）</span>
              <input v-model.number="form.interval_min_sec" type="number" class="hp-num" :min="bounds.min_interval_sec" :max="bounds.max_interval_sec" @input="markCustom" />
            </label>
            <label class="hp-field">
              <span>最长间隔（秒）</span>
              <input v-model.number="form.interval_max_sec" type="number" class="hp-num" :min="bounds.min_interval_sec" :max="bounds.max_interval_sec" @input="markCustom" />
            </label>
            <label class="hp-field">
              <span>每轮条数（{{ bounds.min_round_size }}–{{ bounds.max_round_size }}）</span>
              <input v-model.number="form.round_size" type="number" class="hp-num" :min="bounds.min_round_size" :max="bounds.max_round_size" @input="markCustom" />
            </label>
            <label class="hp-field">
              <span>轮间休息（秒，≥ {{ bounds.min_round_gap_sec }}）</span>
              <input v-model.number="form.round_gap_sec" type="number" class="hp-num" :min="bounds.min_round_gap_sec" :max="1800" @input="markCustom" />
            </label>
            <label class="hp-field">
              <span>每日上限（≤ {{ bounds.max_daily_limit }}）</span>
              <input v-model.number="form.daily_limit" type="number" class="hp-num" :min="1" :max="bounds.max_daily_limit" @input="markCustom" />
            </label>
            <label class="hp-field">
              <span>随机休息概率（%，≤ {{ bounds.max_random_rest_pct }}）</span>
              <input v-model.number="form.random_rest_pct" type="number" class="hp-num" :min="0" :max="bounds.max_random_rest_pct" @input="markCustom" />
            </label>
            <label class="hp-field">
              <span>时间窗口开始</span>
              <input v-model="form.time_start" type="time" class="hp-num" @change="markCustom" />
            </label>
            <label class="hp-field">
              <span>时间窗口结束</span>
              <input v-model="form.time_end" type="time" class="hp-num" @change="markCustom" />
            </label>
          </div>
          <label class="hp-check-inline">
            <input v-model="form.browse_before_send" type="checkbox" @change="markCustom" />
            发送前随机浏览岗位页（更像真人操作）
          </label>
          <label class="hp-field">
            <span>招呼语模板（可选，支持 {job_title} {company} {skills} {name} {city}）</span>
            <el-input
              v-model="form.greeting_template"
              type="textarea"
              :rows="2"
              maxlength="600"
              placeholder="留空使用默认模板：您好，我是{name}，看到{company}的「{job_title}」岗位后很感兴趣…"
            />
          </label>
          <ul class="hp-rules">
            <li v-for="r in safetyRules" :key="r"><el-icon><Check /></el-icon>{{ r }}</li>
          </ul>
        </div>
      </div>

      <div class="hp-actions">
        <button type="button" class="hp-btn is-ghost" :disabled="collecting || previewing || !!activeTask" @click="handleCollect">
          <el-icon><Refresh /></el-icon>{{ collecting ? '采集中…' : '仅采集并评分' }}
        </button>
        <button type="button" class="hp-btn is-primary" :disabled="collecting || previewing || !!activeTask" @click="handlePreview">
          <el-icon><Promotion /></el-icon>{{ previewing ? '正在匹配岗位…' : '一键生成投递计划' }}
        </button>
        <span v-if="activeTask" class="hp-actions-hint">当前有进行中的任务，结束后可发起新任务</span>
        <span v-else class="hp-actions-hint">生成清单后仍需你确认，确认前不会发送任何投递</span>
      </div>
    </section>

    <!-- ── 岗位池 ── -->
    <section class="hp-card hp-pool">
      <div class="hp-card-head">
        <div>
          <h4>岗位池 <em>{{ pool.length }}</em></h4>
          <p>两阶段评分：关键词预筛 + 技能 / 城市 / 岗位描述深度匹配（0–100 分）</p>
        </div>
        <div class="hp-pool-tools">
          <div class="hp-filter-row">
            <button
              v-for="f in poolFilters"
              :key="f.value"
              type="button"
              class="hp-filter"
              :class="{ on: poolFilter === f.value }"
              @click="poolFilter = f.value"
            >
              {{ f.label }}<i>{{ f.count }}</i>
            </button>
          </div>
          <button type="button" class="hp-ghost-btn" @click="openManual">
            <el-icon><Plus /></el-icon>添加岗位
          </button>
        </div>
      </div>

      <div v-if="!filteredPool.length" class="hp-pool-empty">
        <div class="hp-empty-icon"><el-icon :size="22"><Aim /></el-icon></div>
        <p>{{ pool.length ? '该筛选下暂无岗位' : '岗位池还是空的' }}</p>
        <span>输入求职关键词点「一键生成投递计划」会自动采集评分；也可以手动添加具体岗位。</span>
        <div class="hp-empty-ops">
          <button type="button" class="hp-btn is-soft" :disabled="collecting" @click="handleCollect">采集资讯岗位</button>
          <button type="button" class="hp-btn is-ghost" @click="openManual">手动添加岗位</button>
        </div>
      </div>

      <div v-else class="hp-job-grid">
        <article v-for="j in filteredPool" :key="j.id" class="hp-job-card" :class="`is-${j.status}`">
          <div class="hp-job-top">
            <div class="hp-job-score" :class="scoreTone(j.match_score)">
              <b>{{ j.match_score }}</b>
              <span>匹配</span>
            </div>
            <div class="hp-job-main">
              <h5 :title="j.job_title">{{ j.job_title }}</h5>
              <div class="hp-job-meta">
                <span>{{ j.company || j.source_name || j.platform_name }}</span>
                <span v-if="j.city">{{ j.city }}</span>
                <span v-if="j.salary" class="hp-salary">{{ j.salary }}</span>
              </div>
            </div>
            <span class="hp-job-status" :class="`is-${j.status}`">{{ poolStatusLabel(j.status) }}</span>
          </div>
          <div class="hp-job-reasons">
            <span v-for="(r, i) in reasonsOf(j)" :key="i">{{ r }}</span>
          </div>
          <p v-if="j.greeting" class="hp-job-greeting">“{{ j.greeting }}”</p>
          <div class="hp-job-foot">
            <span class="hp-job-src">{{ j.platform_name }} · {{ j.source === 'manual' ? '手动添加' : (j.source_name || '资讯采集') }}</span>
            <div class="hp-job-acts">
              <a v-if="j.job_url" :href="j.job_url" target="_blank" rel="noopener noreferrer">查看岗位 ↗</a>
              <button v-if="j.status !== 'queued'" type="button" class="is-danger" @click="removePoolItem(j)">移除</button>
            </div>
          </div>
        </article>
      </div>
    </section>

    <!-- ── 运行日志 ── -->
    <section class="hp-card hp-log-card">
      <div class="hp-card-head">
        <div>
          <h4>运行日志</h4>
          <p>实时记录采集、评分、人工确认、投递与安全策略触发情况</p>
        </div>
        <button type="button" class="hp-ghost-btn" @click="showLogs = !showLogs">{{ showLogs ? '收起日志' : '展开日志' }}</button>
      </div>
      <div v-if="showLogs" ref="logBox" class="hp-logs">
        <div v-for="l in logs" :key="l.id" class="hp-log" :class="`is-${l.level}`">
          <span class="hp-log-time">{{ l.time }}</span>
          <span class="hp-log-msg">{{ l.message }}</span>
        </div>
        <p v-if="!logs.length" class="hp-log-empty">暂无日志：发起投递计划后，这里会按时间线显示每一步的执行情况。</p>
      </div>
    </section>

    <!-- ── 人工确认层 ── -->
    <el-dialog
      v-model="previewVisible"
      width="700px"
      append-to-body
      destroy-on-close
      class="hunter-confirm-dialog"
      :class="{ 'hunter-dialog-mobile': isMobile }"
      :show-close="false"
    >
      <template #header>
        <div class="hc-dialog-head">
          <span class="hc-dialog-icon"><el-icon><Lock /></el-icon></span>
          <div>
            <b>人工确认 · 投递清单</b>
            <p>确认前不会发送任何投递，请核对岗位、招呼语与节奏</p>
          </div>
        </div>
      </template>
      <div v-if="preview" class="hc-body">
        <div class="hc-summary">
          <div><span>岗位数量</span><b>{{ preview.total }} 条</b></div>
          <div><span>预计耗时</span><b>{{ fmtDuration(preview.estimated_seconds) }}</b></div>
          <div><span>投递节奏</span><b>{{ preview.pace.label || paceLabel(preview.pace.preset) }}</b></div>
          <div><span>时间窗口</span><b>{{ preview.time_start }}–{{ preview.time_end }}</b></div>
        </div>
        <div class="hc-pace-line">
          每条 {{ preview.pace.interval_min_sec }}–{{ preview.pace.interval_max_sec }} 秒 · 每 {{ preview.pace.round_size }} 条休息 {{ preview.pace.round_gap_sec }} 秒 · 每日上限 {{ preview.pace.daily_limit }} 条
          <template v-if="preview.browse_before_send"> · 发送前随机浏览</template>
          · 随机休息 {{ preview.random_rest_pct }}%
        </div>
        <div v-if="preview.outside_window" class="hc-warn">
          <el-icon><Warning /></el-icon>
          当前不在时间窗口内，确认后任务会顺延到下一个窗口开始，不会立即发送。
        </div>
        <div class="hc-list">
          <div v-for="(j, idx) in preview.jobs" :key="j.id" class="hc-job">
            <div class="hc-job-head">
              <span class="hc-rank">{{ idx + 1 }}</span>
              <b>{{ j.job_title }}</b>
              <span class="hc-score" :class="scoreTone(j.match_score)">{{ j.match_score }} 分</span>
            </div>
            <div class="hc-job-meta">
              {{ [j.company || j.source_name || j.platform_name, j.city || '城市不限', j.platform_name].filter(Boolean).join(' · ') }}
            </div>
            <p class="hc-greeting">“{{ j.greeting }}”</p>
          </div>
        </div>
        <div class="hc-safety">
          <p v-for="rule in preview.safety_rules" :key="rule"><el-icon><Check /></el-icon>{{ rule }}</p>
        </div>
        <label class="hc-check">
          <input v-model="confirmChecked" type="checkbox" />
          <span>我已核对以上 {{ preview.total }} 个岗位与招呼语，确认按当前安全节奏开始投递</span>
        </label>
      </div>
      <template #footer>
        <div class="hc-footer">
          <button type="button" class="hp-btn is-ghost" @click="previewVisible = false">取消</button>
          <button
            type="button"
            class="hp-btn is-primary"
            :disabled="!confirmChecked || starting"
            @click="confirmAndStart"
          >
            {{ starting ? '正在创建任务…' : '确认并开始投递' }}
          </button>
        </div>
      </template>
    </el-dialog>

    <!-- ── 手动添加岗位 ── -->
    <el-dialog
      v-model="manualVisible"
      title="添加岗位到岗位池"
      width="580px"
      append-to-body
      destroy-on-close
      class="hunter-manual-dialog"
      :class="{ 'hunter-dialog-mobile': isMobile }"
    >
      <div class="hm-body">
        <div class="hp-form-grid is-two">
          <label class="hp-field">
            <span>岗位名称 *</span>
            <el-input v-model="manualForm.job_title" maxlength="120" placeholder="如：Java 后端开发工程师" />
          </label>
          <label class="hp-field">
            <span>企业名称</span>
            <el-input v-model="manualForm.company" maxlength="120" placeholder="如：某科技公司" />
          </label>
          <label class="hp-field">
            <span>工作城市</span>
            <el-input v-model="manualForm.city" maxlength="60" placeholder="如：成都" />
          </label>
          <label class="hp-field">
            <span>薪资</span>
            <el-input v-model="manualForm.salary" maxlength="60" placeholder="如：8-12K" />
          </label>
          <label class="hp-field">
            <span>目标平台</span>
            <el-select v-model="manualForm.platform_id" clearable placeholder="默认 BOSS直聘" class="hp-full">
              <el-option v-for="p in platforms" :key="p.id" :label="p.name" :value="p.id" />
            </el-select>
          </label>
          <label class="hp-field">
            <span>岗位链接</span>
            <el-input v-model="manualForm.job_url" maxlength="300" placeholder="https://..." />
          </label>
        </div>
        <label class="hp-field">
          <span>岗位描述 / JD（用于匹配评分与招呼语）</span>
          <el-input v-model="manualForm.jd_text" type="textarea" :rows="3" maxlength="2000" placeholder="粘贴岗位职责与任职要求…" />
        </label>
        <label class="hp-field">
          <span>招呼语模板（可选，支持 {job_title} {company} {skills} {name}）</span>
          <el-input v-model="manualForm.greeting_template" type="textarea" :rows="2" maxlength="600" />
        </label>
      </div>
      <template #footer>
        <div class="hc-footer">
          <button type="button" class="hp-btn is-ghost" @click="manualVisible = false">取消</button>
          <button type="button" class="hp-btn is-primary" :disabled="addingJob" @click="submitManual">
            {{ addingJob ? '正在加入…' : '加入岗位池' }}
          </button>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * 智能投递工作台（BossHunter 式安全投递）：
 * 岗位采集 → 两阶段评分 → 人工确认 → 个性化招呼语 → 安全节奏投递 → 运行日志。
 * 内嵌在 CareerWorkspace 的「智能投递」页签，桌面端位于成长档案「个人简历」板块，移动端位于资料页「求职投递」子页。
 */
import { computed, nextTick, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Aim,
  Check,
  CircleClose,
  Lock,
  Plus,
  Promotion,
  Refresh,
  Timer,
  VideoPause,
  VideoPlay,
  Warning,
} from '@element-plus/icons-vue'
import { useResponsive } from '@/composables/useResponsive'
import type { Resume } from '@/api/portfolio'
import {
  addHunterPoolItem,
  collectHunterPool,
  createHunterTask,
  deleteHunterPoolItem,
  getCareerPlatforms,
  getCurrentHunterTask,
  getHunterConfig,
  getHunterPool,
  patchHunterPace,
  pauseHunterTask,
  previewHunterPlan,
  reportHunterRisk,
  resumeHunterTask,
  stopHunterTask,
  type HunterConfig,
  type HunterLog,
  type HunterPlanPayload,
  type HunterPoolItem,
  type HunterPoolStatus,
  type HunterPreview,
  type HunterPreset,
  type HunterTask,
  type HunterTaskItem,
  type JobPlatform,
} from '@/api/career'

const props = withDefaults(defineProps<{
  resumes?: Resume[]
}>(), {
  resumes: () => [],
})

const emit = defineEmits<{
  (e: 'changed'): void
  (e: 'open-applications'): void
}>()

const { isMobile } = useResponsive()

// ==================== 状态 ====================

const config = ref<HunterConfig | null>(null)
const platforms = ref<JobPlatform[]>([])
const pool = ref<HunterPoolItem[]>([])
const poolSummary = ref<Record<string, number>>({})
const poolFilter = ref<'all' | HunterPoolStatus>('all')
const task = ref<HunterTask | null>(null)
const dismissedTaskId = ref<number | null>(null)

const collecting = ref(false)
const previewing = ref(false)
const starting = ref(false)
const savingPace = ref(false)
const addingJob = ref(false)
const busy = ref('')

const showAdvanced = ref(false)
const showLogs = ref(true)
const previewVisible = ref(false)
const preview = ref<HunterPreview | null>(null)
const confirmChecked = ref(false)
const manualVisible = ref(false)

const fetchedAt = ref(Date.now())
const nowMs = ref(Date.now())
const logBox = ref<HTMLElement | null>(null)

let pollTimer: number | null = null
let clockTimer: number | null = null
let lastStatus = ''
let disposed = false

const form = reactive({
  resume_filename: '',
  keyword: '',
  city: '',
  platform_id: null as number | null,
  target_count: 10,
  speed_preset: 'balanced',
  interval_min_sec: 20,
  interval_max_sec: 45,
  round_size: 4,
  round_gap_sec: 90,
  daily_limit: 40,
  time_start: '08:00',
  time_end: '22:00',
  browse_before_send: true,
  random_rest_pct: 5,
  greeting_template: '',
})

const manualForm = reactive({
  job_title: '',
  company: '',
  city: '',
  salary: '',
  platform_id: null as number | null,
  job_url: '',
  jd_text: '',
  greeting_template: '',
})

const bounds = computed(() => config.value?.bounds || {
  min_interval_sec: 3,
  max_interval_sec: 300,
  min_round_gap_sec: 30,
  min_round_size: 1,
  max_round_size: 10,
  max_daily_limit: 100,
  max_target_count: 50,
  max_random_rest_pct: 20,
  default_time_start: '08:00',
  default_time_end: '22:00',
})

const presets = computed<HunterPreset[]>(() => config.value?.presets || [])
const safetyRules = computed(() => config.value?.safety_rules || [])
const quota = computed(() => config.value?.quota || { daily_cap: 100, delivered_today: 0, remaining: 100 })

const activeTask = computed<HunterTask | null>(() => {
  const t = task.value
  return t && (t.status === 'running' || t.status === 'paused') ? t : null
})

const finishedTask = computed<HunterTask | null>(() => {
  const t = task.value
  if (!t || (t.status !== 'completed' && t.status !== 'stopped')) return null
  return t.id === dismissedTaskId.value ? null : t
})

const logs = computed<HunterLog[]>(() => task.value?.logs || [])

const remainingCount = computed(() => {
  const t = activeTask.value
  if (!t) return 0
  return Math.max(0, t.target_count - t.delivered_count - t.failed_count)
})

const progressPct = computed(() => {
  const t = activeTask.value
  if (!t || !t.target_count) return 0
  return Math.min(100, Math.round(((t.delivered_count + t.failed_count) / t.target_count) * 100))
})

const countdownSec = computed(() => {
  const t = activeTask.value
  if (!t || t.status !== 'running') return 0
  const elapsed = Math.floor((nowMs.value - fetchedAt.value) / 1000)
  return Math.max(0, t.next_run_in_sec - elapsed)
})

const nextTaskItem = computed<HunterTaskItem | null>(() => {
  const t = activeTask.value
  if (!t?.items?.length) return null
  return t.items.find((it) => it.status === 'pending') || null
})

const steps = computed(() => {
  const hasPool = pool.value.length > 0
  const hasTask = !!task.value
  const hasDelivered = (task.value?.delivered_count || 0) > 0
  return [
    { title: '采集岗位', sub: '资讯聚合 / 手动添加', done: hasPool, on: !hasPool },
    { title: '两阶段评分', sub: '关键词预筛 + 深度匹配', done: hasPool, on: false },
    { title: '人工确认', sub: '清单 / 招呼语 / 节奏', done: hasTask, on: false },
    { title: '节奏投递', sub: '随机间隔 · 安全上限', done: hasDelivered, on: !!activeTask.value },
  ]
})

const poolFilters = computed(() => {
  const s = poolSummary.value
  return [
    { value: 'all' as const, label: '全部', count: pool.value.length },
    { value: 'pending' as const, label: '待投递', count: s.pending || 0 },
    { value: 'delivered' as const, label: '已投递', count: s.delivered || 0 },
    { value: 'skipped' as const, label: '已跳过', count: s.skipped || 0 },
  ]
})

const filteredPool = computed(() => {
  if (poolFilter.value === 'all') return pool.value
  return pool.value.filter((p) => p.status === poolFilter.value)
})

// ==================== 工具函数 ====================

function scoreTone(score: number) {
  if (score >= 80) return 'is-high'
  if (score >= 60) return 'is-mid'
  return 'is-low'
}

function reasonsOf(j: HunterPoolItem): string[] {
  if (!j.score_reason) return ['基础匹配']
  return j.score_reason.split('；').map((s) => s.trim()).filter(Boolean).slice(0, 4)
}

function poolStatusLabel(s: string) {
  return ({ pending: '待投递', queued: '排队中', delivered: '已投递', skipped: '已跳过' } as Record<string, string>)[s] || s
}

function paceLabel(preset: string) {
  if (preset === 'custom') return '自定义'
  return presets.value.find((p) => p.preset === preset)?.label || preset
}

function formatTime(t: string | null) {
  if (!t) return '—'
  return t.replace('T', ' ').slice(5, 16)
}

function fmtDuration(sec: number) {
  if (!sec || sec <= 0) return '几乎立即完成'
  if (sec < 60) return `约 ${sec} 秒`
  const m = Math.floor(sec / 60)
  const s = sec % 60
  if (m < 60) return s ? `约 ${m} 分 ${s} 秒` : `约 ${m} 分钟`
  return `约 ${Math.floor(m / 60)} 小时 ${m % 60} 分钟`
}

// ==================== 表单与速度 ====================

function applyPreset(p: HunterPreset) {
  form.speed_preset = p.preset
  form.interval_min_sec = p.interval_min_sec
  form.interval_max_sec = p.interval_max_sec
  form.round_size = p.round_size
  form.round_gap_sec = p.round_gap_sec
  form.daily_limit = p.daily_limit
}

function markCustom() {
  form.speed_preset = 'custom'
}

function syncFormFromTask(t: HunterTask) {
  form.speed_preset = t.speed_preset
  form.interval_min_sec = t.interval_min_sec
  form.interval_max_sec = t.interval_max_sec
  form.round_size = t.round_size
  form.round_gap_sec = t.round_gap_sec
  form.daily_limit = t.daily_limit
  form.time_start = t.time_start
  form.time_end = t.time_end
  form.browse_before_send = t.browse_before_send
  form.random_rest_pct = t.random_rest_pct || 0
}

function buildPayload(): HunterPlanPayload {
  const payload: HunterPlanPayload = {
    resume_filename: form.resume_filename || undefined,
    keyword: form.keyword.trim() || undefined,
    city: form.city.trim() || undefined,
    platform_id: form.platform_id ?? undefined,
    target_count: form.target_count,
    speed_preset: form.speed_preset,
    time_start: form.time_start,
    time_end: form.time_end,
    browse_before_send: form.browse_before_send,
    random_rest_pct: form.random_rest_pct,
    greeting_template: form.greeting_template.trim() || undefined,
  }
  if (form.speed_preset === 'custom') {
    payload.interval_min_sec = form.interval_min_sec
    payload.interval_max_sec = form.interval_max_sec
    payload.round_size = form.round_size
    payload.round_gap_sec = form.round_gap_sec
    payload.daily_limit = form.daily_limit
  }
  return payload
}

// ==================== 数据加载 ====================

async function loadConfig() {
  try {
    config.value = await getHunterConfig()
  } catch (e) {
    console.error(e)
  }
}

async function loadPlatforms() {
  try {
    platforms.value = await getCareerPlatforms()
  } catch (e) {
    console.error(e)
  }
}

async function loadPool() {
  try {
    const res = await getHunterPool('all')
    pool.value = res.items || []
    poolSummary.value = res.summary || {}
  } catch (e) {
    console.error(e)
  }
}

async function loadTask() {
  try {
    const res = await getCurrentHunterTask()
    const next = res?.task ?? null
    const prev = task.value
    task.value = next
    fetchedAt.value = Date.now()
    nowMs.value = Date.now()
    if (next && prev && next.id === prev.id && next.delivered_count > prev.delivered_count) {
      emit('changed')
      void loadPool()
      void loadConfig()
    }
    const status = next?.status || ''
    if (lastStatus && status !== lastStatus) {
      if (status === 'completed' || status === 'stopped') {
        emit('changed')
        void loadPool()
        void loadConfig()
      }
      if (status === 'completed' || status === 'stopped' || status === 'paused') {
        void getHunterConfig().then((c) => { config.value = c }).catch(() => {})
      }
    }
    lastStatus = status
  } catch (e) {
    console.error(e)
  }
}

function schedulePoll() {
  if (disposed) return
  if (pollTimer) window.clearTimeout(pollTimer)
  const active = activeTask.value?.status === 'running' || activeTask.value?.status === 'paused'
  pollTimer = window.setTimeout(async () => {
    if (!document.hidden) await loadTask()
    schedulePoll()
  }, active ? 2000 : 15000)
}

function scrollLogsToBottom() {
  if (logBox.value) logBox.value.scrollTop = logBox.value.scrollHeight
}

watch(() => logs.value.length, async () => {
  await nextTick()
  scrollLogsToBottom()
})

watch(() => props.resumes, (list) => {
  if (!form.resume_filename && list.length) form.resume_filename = list[0]?.filename || ''
}, { immediate: true })

// ==================== 操作 ====================

async function handleCollect() {
  collecting.value = true
  try {
    const res = await collectHunterPool({
      keyword: form.keyword.trim() || undefined,
      city: form.city.trim() || undefined,
      platform_id: form.platform_id ?? undefined,
      resume_filename: form.resume_filename || undefined,
      limit: 30,
    })
    await loadPool()
    if (res.added + res.updated > 0) {
      ElMessage.success(`采集并评分完成：新增 ${res.added} 个岗位，更新 ${res.updated} 个`)
    } else {
      ElMessage.info('没有找到匹配的资讯岗位，可以换个关键词，或手动添加岗位')
    }
  } catch (e) {
    console.error(e)
  } finally {
    collecting.value = false
  }
}

async function handlePreview() {
  previewing.value = true
  try {
    const res = await previewHunterPlan(buildPayload())
    preview.value = res
    confirmChecked.value = false
    await loadPool()
    await loadConfig()
    if (!res.total) {
      ElMessage.warning('没有找到可投递的匹配岗位，请调整关键词 / 城市，或先手动添加岗位')
      return
    }
    previewVisible.value = true
  } catch (e) {
    console.error(e)
  } finally {
    previewing.value = false
  }
}

async function confirmAndStart() {
  if (!confirmChecked.value || starting.value) return
  starting.value = true
  try {
    const resume = props.resumes.find((r) => r.filename === form.resume_filename)
    const created = await createHunterTask({
      ...buildPayload(),
      confirmed: true,
      resume_id: resume?.id ?? null,
    })
    task.value = created
    fetchedAt.value = Date.now()
    nowMs.value = Date.now()
    lastStatus = created.status
    previewVisible.value = false
    dismissedTaskId.value = null
    ElMessage.success('投递任务已启动，将按安全节奏逐条执行')
    await Promise.all([loadPool(), loadConfig()])
    schedulePoll()
  } catch (e) {
    console.error(e)
  } finally {
    starting.value = false
  }
}

async function handlePause() {
  const t = activeTask.value
  if (!t) return
  busy.value = 'pause'
  try {
    task.value = await pauseHunterTask(t.id)
    fetchedAt.value = Date.now()
    lastStatus = task.value.status
    ElMessage.info('任务已暂停，可随时继续')
    schedulePoll()
  } catch (e) {
    console.error(e)
  } finally {
    busy.value = ''
  }
}

async function handleResume() {
  const t = activeTask.value
  if (!t) return
  busy.value = 'resume'
  try {
    task.value = await resumeHunterTask(t.id)
    fetchedAt.value = Date.now()
    lastStatus = task.value.status
    ElMessage.success('任务已恢复')
    schedulePoll()
  } catch (e) {
    console.error(e)
  } finally {
    busy.value = ''
  }
}

async function handleStop() {
  const t = activeTask.value
  if (!t) return
  try {
    await ElMessageBox.confirm('终止后未投递的岗位会退回岗位池，确定终止本次任务吗？', '终止确认', {
      type: 'warning',
      confirmButtonText: '终止任务',
      cancelButtonText: '再想想',
    })
  } catch {
    return
  }
  busy.value = 'stop'
  try {
    task.value = await stopHunterTask(t.id)
    lastStatus = task.value.status
    ElMessage.warning('任务已终止')
    await Promise.all([loadPool(), loadConfig()])
    emit('changed')
    schedulePoll()
  } catch (e) {
    console.error(e)
  } finally {
    busy.value = ''
  }
}

async function handleRiskPause() {
  const t = activeTask.value
  if (!t) return
  try {
    await ElMessageBox.confirm(
      '如平台出现验证码、限流或登录墙，请立即熔断暂停。系统不会尝试绕过，确认暂停吗？',
      '风控暂停',
      { type: 'warning', confirmButtonText: '立即暂停', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  busy.value = 'risk'
  try {
    task.value = await reportHunterRisk(t.id)
    lastStatus = task.value.status
    ElMessage.warning('已触发风控熔断暂停，请到平台人工处理后继续')
    schedulePoll()
  } catch (e) {
    console.error(e)
  } finally {
    busy.value = ''
  }
}

async function handleQuickPace(p: HunterPreset) {
  const t = activeTask.value
  if (!t || savingPace.value) return
  savingPace.value = true
  try {
    task.value = await patchHunterPace(t.id, { speed_preset: p.preset })
    fetchedAt.value = Date.now()
    applyPreset(p)
    ElMessage.success(`已切换为「${p.label}」节奏，新节奏将在下一条生效`)
  } catch (e) {
    console.error(e)
  } finally {
    savingPace.value = false
  }
}

async function removePoolItem(j: HunterPoolItem) {
  try {
    await ElMessageBox.confirm(`确定把「${j.job_title}」从岗位池移除吗？`, '移除确认', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deleteHunterPoolItem(j.id)
    pool.value = pool.value.filter((x) => x.id !== j.id)
    await loadPool()
    ElMessage.success('已移除')
  } catch (e) {
    console.error(e)
  }
}

function openManual() {
  manualForm.job_title = ''
  manualForm.company = ''
  manualForm.city = form.city || ''
  manualForm.salary = ''
  manualForm.platform_id = platforms.value.find((p) => p.code === 'boss')?.id ?? null
  manualForm.job_url = ''
  manualForm.jd_text = ''
  manualForm.greeting_template = ''
  manualVisible.value = true
}

async function submitManual() {
  if (!manualForm.job_title.trim()) {
    ElMessage.warning('请填写岗位名称')
    return
  }
  addingJob.value = true
  try {
    await addHunterPoolItem({
      platform_id: manualForm.platform_id ?? null,
      job_title: manualForm.job_title.trim(),
      company: manualForm.company.trim() || undefined,
      city: manualForm.city.trim() || undefined,
      salary: manualForm.salary.trim() || undefined,
      job_url: manualForm.job_url.trim() || undefined,
      jd_text: manualForm.jd_text.trim() || undefined,
      keyword: form.keyword.trim() || undefined,
      greeting_template: manualForm.greeting_template.trim() || undefined,
    })
    manualVisible.value = false
    await loadPool()
    ElMessage.success('已加入岗位池并完成评分')
  } catch (e) {
    console.error(e)
  } finally {
    addingJob.value = false
  }
}

function dismissFinished() {
  dismissedTaskId.value = task.value?.id ?? null
}

function tabToApplications() {
  emit('open-applications')
}

// ==================== 生命周期 ====================

onMounted(async () => {
  disposed = false
  try {
    await Promise.all([loadConfig(), loadPlatforms(), loadPool(), loadTask()])
    const balanced = presets.value.find((p) => p.preset === 'balanced') || presets.value[0]
    if (balanced) applyPreset(balanced)
    if (task.value && (task.value.status === 'running' || task.value.status === 'paused')) {
      syncFormFromTask(task.value)
    }
    lastStatus = task.value?.status || ''
  } catch (e) {
    console.error(e)
  }
  await nextTick()
  scrollLogsToBottom()
  clockTimer = window.setInterval(() => { nowMs.value = Date.now() }, 500)
  schedulePoll()
})

onUnmounted(() => {
  disposed = true
  if (pollTimer) window.clearTimeout(pollTimer)
  if (clockTimer) window.clearInterval(clockTimer)
})

defineExpose({
  reload: async () => { await Promise.all([loadConfig(), loadPool(), loadTask()]) },
})
</script>

<style scoped>
.hunter-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
  color: var(--stu-ink, #111318);
}

/* ── Hero ── */
.hp-hero {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  padding: 20px 22px;
  border-radius: 18px;
  color: #fff;
  background:
    radial-gradient(120% 160% at 100% 0%, rgba(124, 92, 255, .55) 0%, rgba(124, 92, 255, 0) 60%),
    linear-gradient(120deg, #1e2a5a 0%, #2f45c9 52%, #4d6bfe 100%);
  box-shadow: 0 14px 32px rgba(48, 70, 190, .24);
  overflow: hidden;
}
.hp-hero::after {
  content: '';
  position: absolute;
  right: -60px;
  bottom: -80px;
  width: 240px;
  height: 240px;
  border-radius: 50%;
  border: 1px solid rgba(255, 255, 255, .14);
  pointer-events: none;
}
.hp-hero-main { min-width: 0; position: relative; z-index: 1; }
.hp-hero-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, .16);
  font-size: 11px;
  font-weight: 600;
  letter-spacing: .02em;
}
.hp-hero-main h3 {
  margin: 8px 0 4px;
  font-size: 21px;
  font-weight: 750;
  letter-spacing: -.01em;
}
.hp-hero-main p {
  margin: 0;
  max-width: 640px;
  font-size: 12.5px;
  line-height: 1.65;
  color: rgba(255, 255, 255, .82);
}
.hp-hero-tags { display: flex; flex-wrap: wrap; gap: 14px; margin-top: 12px; }
.hp-hero-tags span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 11.5px;
  color: rgba(255, 255, 255, .9);
}
.hp-hero-quota {
  position: relative;
  z-index: 1;
  flex: none;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  padding: 10px 16px;
  border-radius: 14px;
  background: rgba(255, 255, 255, .12);
  border: 1px solid rgba(255, 255, 255, .18);
  backdrop-filter: blur(4px);
}
.hp-quota-num { display: flex; align-items: baseline; gap: 2px; }
.hp-quota-num b { font-size: 28px; font-weight: 760; line-height: 1; font-variant-numeric: tabular-nums; }
.hp-quota-num i { font-style: normal; font-size: 12px; color: rgba(255, 255, 255, .7); }
.hp-hero-quota > span { margin-top: 4px; font-size: 12px; font-weight: 600; }
.hp-hero-quota > small { font-size: 10.5px; color: rgba(255, 255, 255, .68); }

/* ── 步骤条 ── */
.hp-steps {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}
.hp-step {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 12px;
  border-radius: 12px;
  background: var(--stu-surface, #fff);
  border: 1px solid var(--stu-border, #e9ebee);
  min-width: 0;
}
.hp-step i {
  flex: none;
  width: 22px;
  height: 22px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-style: normal;
  font-size: 11px;
  font-weight: 700;
  background: #eef2ff;
  color: #4d6bfe;
}
.hp-step div { display: flex; flex-direction: column; min-width: 0; }
.hp-step b { font-size: 12.5px; font-weight: 650; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.hp-step span { font-size: 10.5px; color: var(--stu-subtle, #8b93a1); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.hp-step.done { border-color: #d6e0ff; background: #f7f9ff; }
.hp-step.done i { background: #4d6bfe; color: #fff; }
.hp-step.on { border-color: #b9c8ff; box-shadow: 0 0 0 2px rgba(77, 107, 254, .1); }

/* ── 任务控制台 ── */
.hp-task {
  padding: 16px 18px;
  border-radius: 16px;
  background: linear-gradient(180deg, #f8faff 0%, var(--stu-surface, #fff) 60%);
  border: 1px solid #d5e0ff;
  box-shadow: 0 8px 24px rgba(77, 107, 254, .09);
}
.hp-task.is-paused { background: linear-gradient(180deg, #fffaf0 0%, var(--stu-surface, #fff) 60%); border-color: #f5dfae; box-shadow: none; }
.hp-task-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; }
.hp-task-title { display: flex; align-items: center; gap: 8px; min-width: 0; }
.hp-task-title b { font-size: 14.5px; }
.hp-live-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #16a34a;
  box-shadow: 0 0 0 4px rgba(22, 163, 74, .16);
  animation: hp-pulse 1.6s ease-in-out infinite;
}
.hp-live-dot.paused { background: #d97706; box-shadow: 0 0 0 4px rgba(217, 119, 6, .16); animation: none; }
@keyframes hp-pulse { 0%, 100% { opacity: 1; } 50% { opacity: .45; } }
.hp-task-id { font-size: 11px; color: var(--stu-subtle, #8b93a1); }
.hp-task-kw { font-size: 11.5px; color: #3d56d6; background: #eef2ff; padding: 1px 8px; border-radius: 999px; }
.hp-task-ops { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.hp-op {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 30px;
  padding: 0 11px;
  border-radius: 8px;
  border: 1px solid var(--stu-border, #e3e7ef);
  background: var(--stu-surface, #fff);
  color: var(--stu-ink-2, #374151);
  font-size: 12px;
  cursor: pointer;
  transition: background .15s, border-color .15s;
}
.hp-op:hover:not(:disabled) { border-color: #b9c8ff; background: #f6f8ff; }
.hp-op:disabled { opacity: .55; cursor: not-allowed; }
.hp-op.is-primary { background: #4d6bfe; border-color: #4d6bfe; color: #fff; }
.hp-op.is-primary:hover:not(:disabled) { background: #3f5bea; border-color: #3f5bea; }
.hp-op.is-warn { color: #b45309; border-color: #f5dfae; background: #fffaf0; }
.hp-op.is-danger { color: #dc2626; border-color: #f6d0d0; background: #fff7f7; }

.hp-progress {
  height: 7px;
  margin: 12px 0 10px;
  border-radius: 999px;
  background: #e9eefc;
  overflow: hidden;
}
.hp-progress-bar {
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #4d6bfe, #7c5cff);
  transition: width .4s ease;
}
.hp-task-stats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; }
.hp-task-stats div {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 10px;
  border-radius: 10px;
  background: rgba(77, 107, 254, .05);
}
.hp-task-stats span { font-size: 11px; color: var(--stu-muted, #6b7280); }
.hp-task-stats b { font-size: 18px; font-weight: 720; font-variant-numeric: tabular-nums; }
.hp-task-stats b.is-ok { color: #16a34a; }
.hp-task-stats b.is-bad { color: #dc2626; }

.hp-task-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  margin-top: 10px;
  font-size: 11.5px;
  line-height: 1.6;
  color: var(--stu-muted, #6b7280);
}
.hp-countdown b { color: #3d56d6; font-size: 13px; font-variant-numeric: tabular-nums; }
.hp-countdown.is-paused { color: #b45309; font-weight: 600; }
.hp-task-error {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin-top: 10px;
  padding: 8px 10px;
  border-radius: 10px;
  background: #fff5f5;
  border: 1px solid #f8d7d7;
  color: #b91c1c;
  font-size: 12px;
  line-height: 1.55;
}
.hp-pace-switch {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px dashed var(--stu-border, #e5e9f2);
}
.hp-pace-label { display: inline-flex; align-items: center; gap: 4px; font-size: 11.5px; color: var(--stu-muted, #6b7280); margin-right: 2px; }
.hp-pace-chip {
  height: 26px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid var(--stu-border, #dfe4ee);
  background: var(--stu-surface, #fff);
  color: var(--stu-ink-2, #374151);
  font-size: 11.5px;
  cursor: pointer;
  transition: all .15s;
}
.hp-pace-chip:hover:not(:disabled) { border-color: #b9c8ff; color: #3d56d6; }
.hp-pace-chip.on { background: #4d6bfe; border-color: #4d6bfe; color: #fff; font-weight: 600; }
.hp-pace-chip:disabled { opacity: .6; cursor: wait; }
.hp-pace-hint { font-size: 10.5px; color: var(--stu-subtle, #9aa0a6); }
.hp-next-item {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 10px;
  padding: 8px 10px;
  border-radius: 10px;
  background: rgba(77, 107, 254, .05);
  font-size: 12px;
}
.hp-next-label { font-size: 10.5px; color: #3d56d6; font-weight: 700; padding: 1px 6px; border-radius: 6px; background: #e4ebff; }
.hp-next-item b { font-weight: 650; }
.hp-next-item > span:not(.hp-next-label):not(.hp-next-score) { color: var(--stu-muted, #6b7280); }
.hp-next-score { margin-left: auto; color: #16a34a; font-weight: 600; }

/* ── 完成摘要 ── */
.hp-done-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 12px 16px;
  border-radius: 14px;
  background: #f4fbf6;
  border: 1px solid #cdebd7;
}
.hp-done-main { display: flex; align-items: center; gap: 10px; min-width: 0; }
.hp-done-icon {
  flex: none;
  width: 30px;
  height: 30px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: #16a34a;
  color: #fff;
}
.hp-done-icon.stopped { background: #9aa0a6; }
.hp-done-main b { font-size: 13px; }
.hp-done-main p { margin: 2px 0 0; font-size: 11.5px; color: var(--stu-muted, #6b7280); }
.hp-done-ops { display: flex; align-items: center; gap: 12px; }
.hp-link-btn { background: none; border: none; padding: 0; font-size: 12px; color: #3d56d6; cursor: pointer; }
.hp-link-btn.is-muted { color: var(--stu-subtle, #8b93a1); }

/* ── 卡片通用 ── */
.hp-card {
  padding: 16px 18px;
  border-radius: 16px;
  background: var(--stu-surface, #fff);
  border: 1px solid var(--stu-border, #e9ebee);
  box-shadow: 0 1px 3px rgba(17, 19, 24, .03);
}
.hp-card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
.hp-card-head h4 {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 3px;
  font-size: 14.5px;
  font-weight: 700;
}
.hp-card-head h4 em {
  font-style: normal;
  font-size: 11px;
  font-weight: 600;
  padding: 0 7px;
  border-radius: 999px;
  background: #eef2ff;
  color: #3d56d6;
}
.hp-card-head p { margin: 0; font-size: 12px; line-height: 1.55; color: var(--stu-muted, #6b7280); }
.hp-ghost-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 30px;
  padding: 0 10px;
  border-radius: 8px;
  border: 1px solid var(--stu-border, #e3e7ef);
  background: transparent;
  color: var(--stu-ink-2, #374151);
  font-size: 12px;
  cursor: pointer;
  transition: all .15s;
}
.hp-ghost-btn:hover { border-color: #b9c8ff; color: #3d56d6; background: #f6f8ff; }

/* ── 表单 ── */
.hp-form-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
  gap: 10px 12px;
}
.hp-form-grid.is-two { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.hp-field { display: flex; flex-direction: column; gap: 5px; min-width: 0; }
.hp-field > span { font-size: 11.5px; color: var(--stu-muted, #6b7280); font-weight: 550; }
.hp-field-target { max-width: 170px; }
.hp-full { width: 100% !important; }
.hp-num {
  width: 100%;
  height: 32px;
  padding: 0 10px;
  border-radius: 8px;
  border: 1px solid var(--stu-border, #dfe4ee);
  background: var(--stu-surface, #fff);
  color: var(--stu-ink, #111318);
  font-size: 12.5px;
  outline: none;
  box-sizing: border-box;
  transition: border-color .15s, box-shadow .15s;
}
.hp-num:focus { border-color: #7b93ff; box-shadow: 0 0 0 3px rgba(77, 107, 254, .12); }
.hp-check-inline { display: inline-flex; align-items: center; gap: 6px; font-size: 12px; color: var(--stu-ink-2, #374151); cursor: pointer; }

/* ── 速度 ── */
.hp-speed-block { margin-top: 14px; }
.hp-speed-head { display: flex; align-items: baseline; gap: 8px; flex-wrap: wrap; margin-bottom: 8px; }
.hp-speed-head b { font-size: 13px; }
.hp-speed-head span { font-size: 11.5px; color: var(--stu-subtle, #8b93a1); }
.hp-speed-presets {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}
.hp-speed-btn {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  border-radius: 12px;
  border: 1px solid var(--stu-border, #e3e7ef);
  background: var(--stu-surface, #fff);
  text-align: left;
  cursor: pointer;
  color: var(--stu-ink, #111318);
  transition: border-color .16s, box-shadow .16s, background .16s, transform .16s;
  min-width: 0;
}
.hp-speed-btn:hover { border-color: #b9c8ff; transform: translateY(-1px); }
.hp-speed-btn.on {
  border-color: #4d6bfe;
  background: linear-gradient(180deg, #f4f7ff 0%, #fff 100%);
  box-shadow: 0 0 0 2px rgba(77, 107, 254, .14);
}
.hp-speed-top { display: flex; align-items: baseline; justify-content: space-between; gap: 6px; }
.hp-speed-top b { font-size: 13px; font-weight: 700; }
.hp-speed-top span { font-size: 11px; color: #3d56d6; font-weight: 600; white-space: nowrap; }
.hp-speed-btn small { font-size: 10.5px; line-height: 1.45; color: var(--stu-muted, #6b7280); display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.hp-speed-btn em { font-style: normal; font-size: 10px; color: var(--stu-subtle, #9aa0a6); }
.hp-speed-summary {
  margin: 10px 0 0;
  font-size: 11.5px;
  line-height: 1.6;
  color: var(--stu-muted, #6b7280);
}
.hp-speed-summary b { color: #2f45c9; font-weight: 650; }
.hp-adv {
  margin-top: 12px;
  padding: 12px;
  border-radius: 12px;
  background: #fafbff;
  border: 1px dashed #d5deff;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.hp-adv-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px 10px; }
.hp-rules { margin: 0; padding: 0; list-style: none; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 4px 12px; }
.hp-rules li { display: flex; align-items: flex-start; gap: 4px; font-size: 11px; line-height: 1.5; color: var(--stu-muted, #6b7280); }
.hp-rules li .el-icon { color: #16a34a; margin-top: 2px; flex: none; }

.hp-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; margin-top: 16px; }
.hp-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  height: 36px;
  padding: 0 16px;
  border-radius: 10px;
  border: 1px solid transparent;
  font-size: 13px;
  font-weight: 650;
  cursor: pointer;
  transition: all .16s;
  white-space: nowrap;
}
.hp-btn:disabled { opacity: .55; cursor: not-allowed; }
.hp-btn.is-primary {
  color: #fff;
  background: linear-gradient(135deg, #4d6bfe, #6a5cff);
  box-shadow: 0 6px 16px rgba(77, 107, 254, .28);
}
.hp-btn.is-primary:hover:not(:disabled) { filter: brightness(1.04); transform: translateY(-1px); }
.hp-btn.is-ghost { background: var(--stu-surface, #fff); border-color: var(--stu-border, #dfe4ee); color: var(--stu-ink-2, #374151); }
.hp-btn.is-ghost:hover:not(:disabled) { border-color: #b9c8ff; color: #3d56d6; }
.hp-btn.is-soft { background: #eef2ff; color: #3d56d6; border-color: transparent; }
.hp-btn.is-soft:hover:not(:disabled) { background: #e2e9ff; }
.hp-actions-hint { font-size: 11.5px; color: var(--stu-subtle, #8b93a1); }

/* ── 岗位池 ── */
.hp-pool-tools { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.hp-filter-row { display: flex; align-items: center; gap: 4px; flex-wrap: wrap; }
.hp-filter {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 28px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid transparent;
  background: #f3f5fa;
  color: var(--stu-ink-2, #5a6478);
  font-size: 11.5px;
  cursor: pointer;
  transition: all .15s;
}
.hp-filter i { font-style: normal; font-size: 10px; opacity: .75; }
.hp-filter.on { background: #1e2a5a; color: #fff; }
.hp-pool-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 26px 16px;
  border-radius: 14px;
  border: 1px dashed var(--stu-border, #dfe4ee);
  background: #fafbff;
  text-align: center;
}
.hp-empty-icon {
  width: 42px;
  height: 42px;
  border-radius: 12px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: #eef2ff;
  color: #4d6bfe;
}
.hp-pool-empty p { margin: 4px 0 0; font-size: 13px; font-weight: 650; }
.hp-pool-empty > span { max-width: 440px; font-size: 11.5px; line-height: 1.6; color: var(--stu-muted, #6b7280); }
.hp-empty-ops { display: flex; gap: 8px; margin-top: 8px; flex-wrap: wrap; justify-content: center; }
.hp-job-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 10px;
}
.hp-job-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 12px 13px;
  border-radius: 13px;
  border: 1px solid var(--stu-border, #e9ebee);
  background: var(--stu-surface, #fff);
  transition: border-color .16s, box-shadow .16s;
  min-width: 0;
}
.hp-job-card:hover { border-color: #c9d6ff; box-shadow: 0 6px 18px rgba(77, 107, 254, .08); }
.hp-job-card.is-delivered { background: #fbfefc; }
.hp-job-card.is-queued { border-color: #c9d6ff; background: #f8faff; }
.hp-job-top { display: flex; align-items: flex-start; gap: 10px; }
.hp-job-score {
  flex: none;
  width: 44px;
  height: 44px;
  border-radius: 12px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  line-height: 1.05;
  background: #eef2ff;
  color: #3d56d6;
}
.hp-job-score b { font-size: 16px; font-weight: 760; font-variant-numeric: tabular-nums; }
.hp-job-score span { font-size: 9px; opacity: .8; }
.hp-job-score.is-high { background: #e8f8ef; color: #15803d; }
.hp-job-score.is-mid { background: #eef2ff; color: #3d56d6; }
.hp-job-score.is-low { background: #f3f4f6; color: #6b7280; }
.hp-job-main { flex: 1; min-width: 0; }
.hp-job-main h5 {
  margin: 0;
  font-size: 13px;
  font-weight: 650;
  line-height: 1.45;
  color: var(--stu-ink, #111318);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.hp-job-meta { display: flex; flex-wrap: wrap; gap: 2px 8px; margin-top: 3px; font-size: 11px; color: var(--stu-muted, #6b7280); }
.hp-salary { color: #d97706; font-weight: 600; }
.hp-job-status {
  flex: none;
  font-size: 10.5px;
  padding: 1px 7px;
  border-radius: 999px;
  background: #eef2ff;
  color: #3d56d6;
}
.hp-job-status.is-delivered { background: #e7f8ef; color: #15803d; }
.hp-job-status.is-skipped { background: #f1f3f5; color: #6b7280; }
.hp-job-status.is-queued { background: #fff4e5; color: #b45309; }
.hp-job-status.is-pending { background: #eef2ff; color: #3d56d6; }
.hp-job-reasons { display: flex; flex-wrap: wrap; gap: 4px; }
.hp-job-reasons span {
  font-size: 10.5px;
  padding: 1px 7px;
  border-radius: 6px;
  background: #f3f5fa;
  color: var(--stu-ink-2, #5a6478);
}
.hp-job-greeting {
  margin: 0;
  padding: 7px 9px;
  border-radius: 9px;
  background: #fafbff;
  border-left: 2px solid #c9d6ff;
  font-size: 11.5px;
  line-height: 1.6;
  color: var(--stu-muted, #6b7280);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.hp-job-foot { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-top: auto; }
.hp-job-src { font-size: 10.5px; color: var(--stu-subtle, #9aa0a6); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.hp-job-acts { display: flex; align-items: center; gap: 10px; flex: none; }
.hp-job-acts a, .hp-job-acts button { font-size: 11.5px; background: none; border: none; padding: 0; cursor: pointer; color: #3d56d6; text-decoration: none; }
.hp-job-acts button.is-danger { color: #dc2626; }

/* ── 日志 ── */
.hp-log-card .hp-card-head { margin-bottom: 8px; }
.hp-logs {
  max-height: 200px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 8px 10px;
  border-radius: 10px;
  background: #0f1424;
  color: #dbe2f5;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 11.5px;
  line-height: 1.6;
  scrollbar-width: thin;
}
.hp-log { display: flex; gap: 8px; }
.hp-log-time { flex: none; color: #7c87a8; }
.hp-log-msg { min-width: 0; word-break: break-word; }
.hp-log.is-ok .hp-log-msg { color: #86efac; }
.hp-log.is-warn .hp-log-msg { color: #fcd34d; }
.hp-log.is-error .hp-log-msg { color: #fca5a5; }
.hp-log-empty { margin: 0; color: #8b95b5; }

/* ── 对话框（teleport 到 body，内部自定义类仍带 scope 属性） ── */
.hc-dialog-head { display: flex; align-items: center; gap: 10px; }
.hc-dialog-icon {
  flex: none;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(135deg, #4d6bfe, #6a5cff);
  color: #fff;
}
.hc-dialog-head b { font-size: 15px; color: #111318; display: block; line-height: 1.35; }
.hc-dialog-head p { margin: 1px 0 0; font-size: 11.5px; color: #6b7280; }
.hc-body { display: flex; flex-direction: column; gap: 10px; }
.hc-summary { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; }
.hc-summary div { padding: 8px 10px; border-radius: 10px; background: #f6f8ff; display: flex; flex-direction: column; gap: 2px; }
.hc-summary span { font-size: 10.5px; color: #6b7280; }
.hc-summary b { font-size: 13px; color: #111318; }
.hc-pace-line { font-size: 11.5px; color: #6b7280; line-height: 1.55; }
.hc-warn {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 7px 10px;
  border-radius: 9px;
  background: #fffaf0;
  border: 1px solid #f5dfae;
  color: #b45309;
  font-size: 11.5px;
}
.hc-list {
  max-height: 240px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding-right: 2px;
  scrollbar-width: thin;
}
.hc-job { padding: 8px 10px; border-radius: 10px; border: 1px solid #e9edf6; background: #fff; }
.hc-job-head { display: flex; align-items: center; gap: 6px; }
.hc-rank {
  flex: none;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 10px;
  font-weight: 700;
  background: #eef2ff;
  color: #3d56d6;
}
.hc-job-head b { font-size: 12.5px; flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.hc-score { flex: none; font-size: 11px; font-weight: 650; color: #15803d; }
.hc-score.is-mid { color: #3d56d6; }
.hc-score.is-low { color: #6b7280; }
.hc-job-meta { margin: 3px 0 0 24px; font-size: 11px; color: #6b7280; }
.hc-greeting {
  margin: 5px 0 0 24px;
  padding: 5px 8px;
  border-radius: 7px;
  background: #fafbff;
  border-left: 2px solid #c9d6ff;
  font-size: 11px;
  line-height: 1.55;
  color: #5a6478;
}
.hc-safety {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px 10px;
  padding: 9px 10px;
  border-radius: 10px;
  background: #f4fbf6;
  border: 1px solid #cdebd7;
}
.hc-safety p { margin: 0; display: flex; align-items: flex-start; gap: 4px; font-size: 11px; line-height: 1.5; color: #166534; }
.hc-safety .el-icon { flex: none; margin-top: 2px; }
.hc-check {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 9px 10px;
  border-radius: 10px;
  background: #f6f8ff;
  font-size: 12px;
  color: #1f2a44;
  cursor: pointer;
  user-select: none;
}
.hc-check input { width: 15px; height: 15px; accent-color: #4d6bfe; cursor: pointer; }
.hc-footer { display: flex; justify-content: flex-end; gap: 8px; }
.hm-body { display: flex; flex-direction: column; gap: 10px; }

:global(.hunter-confirm-dialog .el-dialog),
:global(.hunter-manual-dialog .el-dialog) { border-radius: 16px; overflow: hidden; }
:global(.hunter-confirm-dialog .el-dialog__body),
:global(.hunter-manual-dialog .el-dialog__body) { padding-top: 6px; }
:global(.hunter-dialog-mobile) { width: 92vw !important; max-width: 92vw; }

/* ── 深色主题 ── */
html.dark .hp-hero { box-shadow: 0 14px 32px rgba(0, 0, 0, .35); }
html.dark .hp-step { background: var(--stu-surface, #1a1d23); border-color: var(--stu-border, #2a2e36); }
html.dark .hp-step.done { background: #1d2440; border-color: #33427a; }
html.dark .hp-step i { background: #232a44; color: #9db1ff; }
html.dark .hp-step.done i { background: #4d6bfe; color: #fff; }
html.dark .hp-task { background: linear-gradient(180deg, #1c2338 0%, #1a1d23 60%); border-color: #34427a; box-shadow: none; }
html.dark .hp-task.is-paused { background: #211f1a; border-color: #5a4a22; }
html.dark .hp-op { background: #232733; border-color: #343b4a; color: #c6ccd8; }
html.dark .hp-op:hover:not(:disabled) { background: #2a3040; border-color: #4d6bfe; }
html.dark .hp-task-stats div, html.dark .hp-next-item { background: rgba(77, 107, 254, .14); }
html.dark .hp-pace-chip { background: #232733; border-color: #343b4a; color: #c6ccd8; }
html.dark .hp-pace-chip.on { background: #4d6bfe; border-color: #4d6bfe; color: #fff; }
html.dark .hp-done-card { background: #16241c; border-color: #264d36; }
html.dark .hp-card { background: var(--stu-surface, #1a1d23); border-color: var(--stu-border, #2a2e36); box-shadow: none; }
html.dark .hp-ghost-btn { border-color: #343b4a; color: #c6ccd8; }
html.dark .hp-ghost-btn:hover { background: #232a44; }
html.dark .hp-num { background: #15181e; border-color: #343b4a; color: #e6e8ee; }
html.dark .hp-speed-btn { background: var(--stu-surface, #1a1d23); border-color: #2f3440; color: #e6e8ee; }
html.dark .hp-speed-btn.on { border-color: #4d6bfe; background: linear-gradient(180deg, #1d2748 0%, #1a1d23 100%); }
html.dark .hp-speed-top span { color: #9db1ff; }
html.dark .hp-adv { background: #171b26; border-color: #33427a; }
html.dark .hp-btn.is-ghost { background: #1a1d23; border-color: #343b4a; color: #c6ccd8; }
html.dark .hp-btn.is-soft { background: #1f2a4d; color: #9db1ff; }
html.dark .hp-filter { background: #232733; color: #a8b0c0; }
html.dark .hp-filter.on { background: #e8e8ea; color: #14171c; }
html.dark .hp-pool-empty { background: #171b26; border-color: #343b4a; }
html.dark .hp-empty-icon { background: #1f2a4d; color: #9db1ff; }
html.dark .hp-job-card { background: var(--stu-surface, #1a1d23); border-color: #2a2e36; }
html.dark .hp-job-card.is-delivered { background: #16241c; }
html.dark .hp-job-card.is-queued { background: #1c2338; border-color: #34427a; }
html.dark .hp-job-status.is-pending { background: #1f2a4d; color: #9db1ff; }
html.dark .hp-job-status.is-queued { background: #3a2e16; color: #fbbf24; }
html.dark .hp-job-status.is-delivered { background: #163222; color: #6ee7a0; }
html.dark .hp-job-status.is-skipped { background: #2a2e36; color: #9aa0a6; }
html.dark .hp-job-reasons span { background: #232733; color: #b3bac7; }
html.dark .hp-job-greeting { background: #171b26; border-left-color: #3d4d8f; color: #a8b0c0; }
html.dark .hp-log-time { color: #7c87a8; }

/* ── 移动端 ── */
.hunter-panel.is-mobile .hp-hero { flex-direction: column; align-items: stretch; padding: 16px; }
.hunter-panel.is-mobile .hp-hero-quota { align-items: center; flex-direction: row; justify-content: space-between; gap: 10px; padding: 8px 12px; }
.hunter-panel.is-mobile .hp-hero-quota > span, .hunter-panel.is-mobile .hp-hero-quota > small { display: none; }
.hunter-panel.is-mobile .hp-quota-num b { font-size: 22px; }
.hunter-panel.is-mobile .hp-steps { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.hunter-panel.is-mobile .hp-card { padding: 14px 12px; }
.hunter-panel.is-mobile .hp-form-grid, .hunter-panel.is-mobile .hp-form-grid.is-two { grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
.hunter-panel.is-mobile .hp-field-target { max-width: none; }
.hunter-panel.is-mobile .hp-speed-presets { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.hunter-panel.is-mobile .hp-adv-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.hunter-panel.is-mobile .hp-rules { grid-template-columns: 1fr; }
.hunter-panel.is-mobile .hp-task { padding: 14px 12px; }
.hunter-panel.is-mobile .hp-task-stats { grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 5px; }
.hunter-panel.is-mobile .hp-task-stats div { padding: 6px; }
.hunter-panel.is-mobile .hp-task-stats b { font-size: 16px; }
.hunter-panel.is-mobile .hp-job-grid { grid-template-columns: 1fr; }
.hunter-panel.is-mobile .hp-actions { gap: 8px; }
.hunter-panel.is-mobile .hp-actions .hp-btn { flex: 1; }
.hunter-panel.is-mobile .hp-actions-hint { flex-basis: 100%; }
.hunter-panel.is-mobile .hc-summary { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.hunter-panel.is-mobile .hc-safety { grid-template-columns: 1fr; }
.hunter-panel.is-mobile .hc-greeting { margin-left: 0; }
.hunter-panel.is-mobile .hc-job-meta { margin-left: 0; }
</style>
