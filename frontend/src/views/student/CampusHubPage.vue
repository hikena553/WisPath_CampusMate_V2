<template>
  <div
    v-if="!isMobile"
    ref="pageRootRef"
    class="stu-campus-hub stu-page"
    :class="{ 'is-community-only': communityOnly }"
    @scroll.passive="syncCommunityStuck"
  >
    <div class="news-desk" :class="{ 'is-wide': !showNewsChrome }">
      <div class="news-main">
        <!-- 焦点速览置顶：多条重点资讯自动轮播，可左右切换 -->
        <div v-if="showNewsChrome && !tabLoading && featureLeads.length" class="campus-feature">
          <el-carousel
            class="feature-carousel"
            height="var(--feature-height, 200px)"
            :interval="5200"
            arrow="hover"
            loop
            indicator-position="none"
          >
            <el-carousel-item v-for="item in featureLeads" :key="item.key">
              <button type="button" class="feature-lead" @click="item.open?.()">
                <span class="feature-copy">
                  <span class="feature-kicker">{{ item.category }}</span>
                  <strong class="feature-title">{{ item.title }}</strong>
                  <span v-if="item.summary" class="feature-desc">{{ item.summary }}</span>
                  <span class="feature-meta">
                    <em>{{ item.meta || item.source }}</em>
                    <i>{{ featureActionLabel }}</i>
                  </span>
                </span>
                <span
                  class="feature-visual"
                  :class="item.image && !failedImages.has(item.image) ? 'has-image' : `feature-tone-${item.tone} is-mark`"
                >
                  <!-- 图未加载/失败时先看到分类字标，避免白卡右半边空着 -->
                  <span class="feature-visual-mark" aria-hidden="true">{{ item.thumb }}</span>
                  <img
                    v-if="item.image && !failedImages.has(item.image)"
                    :src="item.image"
                    :alt="item.title"
                    @error="markImageFailed(item.image)"
                  />
                </span>
              </button>
            </el-carousel-item>
          </el-carousel>
        </div>

        <section class="hub-surface">
      <!-- 资讯页签的工具栏；独立社区页不用这一行 -->
      <div v-if="!communityOnly" class="hub-toolbar">
        <div class="hub-tabs" role="tablist" aria-label="资讯中心分类">
          <button
            v-for="t in tabs"
            :key="t.key"
            type="button"
            class="hub-tab"
            :class="{ 'is-active': tab === t.key }"
            role="tab"
            :aria-selected="tab === t.key"
            @click="switchTab(t.key)"
          >{{ t.label }}</button>
        </div>
        <form class="hub-search" @submit.prevent="submitHubSearch">
          <el-icon :size="15"><Search /></el-icon>
          <input
            v-model="keyword" type="search" :placeholder="searchPlaceholder" aria-label="搜索当前分类"
            @focus="hubAssistOpen = true" @blur="closeHubAssist" @keydown.esc="hubAssistOpen = false"
          />
          <button v-if="keyword" type="button" class="hub-search-clear" aria-label="清空搜索" @click="keyword = ''">×</button>
          <SearchAssistPanel
            v-if="hubAssistOpen && (hubHistory.length || hubSearchRecommendations.length)"
            :history="hubHistory"
            :recommendations="hubSearchRecommendations"
            recommend-title="热门内容"
            @pick="pickHubSearch"
            @remove-history="removeHubHistory"
            @clear-history="clearHubHistory"
          />
        </form>
        <div class="hub-toolbar-actions">
          <StuButton variant="ghost" size="sm" :loading="refreshing" @click="refreshCurrent">刷新</StuButton>
        </div>
      </div>

      <div v-if="tab === 'resources'" class="hub-subbar">
        <button
          v-for="f in resourceFilters"
          :key="f.key"
          type="button"
          class="hub-chip"
          :class="{ 'is-active': resourceFilter === f.key }"
          @click="resourceFilter = f.key"
        >{{ f.label }}</button>
      </div>

      <!-- 外部学习平台：平台卡 + 手动补录学习记录 -->
      <section v-if="tab === 'resources' && platforms.length" class="platform-strip">
        <div class="platform-strip-head">
          <div>
            <b>外部学习平台</b>
            <span>点卡片新窗口打开；学完后可手动补录时长，计入周报。</span>
          </div>
          <button type="button" class="platform-record-btn" @click="recordVisible = true">补录学习记录</button>
        </div>
        <div class="platform-grid">
          <button
            v-for="p in platforms" :key="p.id" type="button"
            class="platform-card" @click="openPlatform(p)"
          >
            <span class="platform-logo">{{ firstChar(p.name) }}</span>
            <span class="platform-info">
              <b>{{ p.name }}</b>
              <small>{{ p.description || '外部学习平台' }}</small>
            </span>
            <em>{{ platformCategoryLabel(p.category) }}</em>
          </button>
        </div>
      </section>

      <!-- 独立社区页：分类 + 圈子 + 搜索 + 刷新/发帖 全部收进同一行 -->
      <div
        v-else-if="tab === 'community'"
        ref="communitySubbarRef"
        class="hub-subbar community-subbar"
        :class="{ 'is-stuck': communitySubbarStuck }"
      >
        <div
          class="community-cats"
          @pointerdown="onCatsDragDown"
          @pointermove="onCatsDragMove"
          @pointerup="onCatsDragEnd"
          @pointerleave="onCatsDragEnd"
        >
          <button
            type="button"
            class="hub-chip"
            :class="{ 'is-active': activeCircleId === null }"
            @click="onCatsClick($event, null)"
          >全部</button>
          <button
            v-for="c in studentCircles"
            :key="c.id"
            type="button"
            class="hub-chip"
            :class="{ 'is-active': activeCircleId === c.id }"
            @click="onCatsClick($event, c)"
          >{{ c.name }}</button>
        </div>
        <div class="community-right">
          <div class="community-tools">
            <el-dropdown trigger="click" popper-class="circle-switch-menu" @command="onCircleCommand">
              <button type="button" class="circle-switch-btn" aria-label="选择圈子">
                <span>{{ circleButtonLabel }}</span>
                <el-icon :size="12"><ArrowDown /></el-icon>
              </button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item :command="0">全校广场</el-dropdown-item>
                  <el-dropdown-item
                    v-for="(c, ci) in circles"
                    :key="c.id"
                    :command="c.id"
                    :divided="ci === 0"
                  >
                    {{ c.name }}<template v-if="!c.joined && !c.is_owner"> · 未加入</template>
                  </el-dropdown-item>
                  <el-dropdown-item divided command="discover">发现圈子</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
            <button type="button" class="community-interact-btn" @click="interactionsOpen = true">
              <el-icon :size="15"><Bell /></el-icon>
              <span>互动</span>
              <i v-if="forumUnread" class="community-interact-badge">{{ forumUnread > 99 ? '99+' : forumUnread }}</i>
            </button>
            <button type="button" class="manage-link" @click="circlePanelOpen = true">发现圈子</button>
          </div>
          <form class="hub-search community-search" @submit.prevent="submitHubSearch">
            <el-icon :size="15"><Search /></el-icon>
            <input
              v-model="keyword" type="search" :placeholder="searchPlaceholder" aria-label="搜索当前分类"
              @focus="hubAssistOpen = true" @blur="closeHubAssist" @keydown.esc="hubAssistOpen = false"
            />
            <button v-if="keyword" type="button" class="hub-search-clear" aria-label="清空搜索" @click="keyword = ''">×</button>
            <SearchAssistPanel
              v-if="hubAssistOpen && (hubHistory.length || hubSearchRecommendations.length)"
              :history="hubHistory"
              :recommendations="hubSearchRecommendations"
              recommend-title="热门内容"
              @pick="pickHubSearch"
              @remove-history="removeHubHistory"
              @clear-history="clearHubHistory"
            />
          </form>
          <div class="hub-toolbar-actions">
            <StuButton variant="ghost" size="sm" :loading="refreshing" @click="refreshCurrent">刷新</StuButton>
            <StuButton variant="primary" size="sm" @click="openCompose">发帖</StuButton>
          </div>
        </div>
      </div>

      <div v-if="tabLoading" class="hub-skeleton" aria-hidden="true">
        <div v-for="i in 5" :key="i" class="hub-skeleton-row">
          <div class="hub-skeleton-copy">
            <i class="sk-line w30" />
            <i class="sk-line w85" />
            <i class="sk-line w60" />
          </div>
          <span class="hub-skeleton-thumb" />
        </div>
      </div>

      <template v-else-if="tab === 'community'">
        <div v-if="displayCommunityRows.length" class="feed-heading">
          <b>最新动态</b>
          <span>{{ displayCommunityRows.length }} 条</span>
        </div>
        <div v-if="displayCommunityRows.length" ref="waterfallRef" class="community-waterfall">
          <div v-for="(col, ci) in communityColumns" :key="ci" class="wf-col">
            <article
              v-for="p in col"
              :id="`community-post-${p.id}`"
              :key="p.id"
              class="wf-card"
              @click="openCommunityDetail(p)"
            >
              <div class="wf-cover" :class="communityCoverImage(p) ? 'has-image' : `tone-${communityCoverTone(p)}`">
                <img v-if="communityCoverImage(p)" :src="communityCoverImage(p)" alt="" loading="lazy" />
                <p v-else class="wf-cover-text">{{ communityCoverText(p) }}</p>
                <span class="wf-cat">{{ p.category }}</span>
              </div>
              <div class="wf-body">
                <h3 class="wf-title">{{ p.title }}</h3>
                <p v-if="p.summary" class="wf-summary">{{ p.summary }}</p>
                <div class="wf-foot">
                  <span class="wf-author">
                    <el-avatar v-if="p.author_avatar" :size="20" :src="p.author_avatar">{{ p.author_name?.[0] }}</el-avatar>
                    <img v-else class="wf-mascot-avatar" :src="siteMascot" :alt="p.author_name || '匿名同学'" />
                    <b>{{ p.author_name || '匿名同学' }}</b>
                  </span>
                  <div class="wf-stats">
                    <button
                      type="button"
                      class="wf-like"
                      :class="{ 'is-on': p.liked }"
                      :aria-label="p.liked ? '取消点赞' : '点赞'"
                      @click.stop="like(p)"
                    >
                      <el-icon :size="15"><Pointer /></el-icon>
                      <span>{{ p.like_count }}</span>
                    </button>
                    <button
                      type="button"
                      class="wf-comment"
                      title="评论"
                      @click.stop="openCommunityDetail(p, true)"
                    >
                      <el-icon :size="15"><ChatDotRound /></el-icon>
                      <span>{{ p.comment_count }}</span>
                    </button>
                  </div>
                </div>
              </div>
            </article>
          </div>
        </div>
        <div v-if="displayCommunityRows.length > communityShown || communityHasMore" class="community-more">
          <button type="button" :disabled="communityLoadingMore" @click="loadMoreCommunity">
            {{ communityLoadingMore ? '加载中…' : (displayCommunityRows.length > communityShown ? `加载更多 · 还有 ${displayCommunityRows.length - communityShown} 条` : '加载更多') }}
          </button>
        </div>
        <StuEmpty v-if="!displayCommunityRows.length" title="这里还没有动态" description="换个分类看看，或者发一条自己的学习进度。">
          <template #action>
            <StuButton variant="soft" size="sm" @click="openCompose">发帖</StuButton>
          </template>
        </StuEmpty>
      </template>

      <template v-else>
        <div v-if="displayRows.length" class="feed-heading">
          <b v-if="tab === 'notice'">教务处通知</b>
          <b v-else>最新{{ tab === 'resources' ? '资源' : '资讯' }}</b>
          <div class="feed-heading-right">
            <span class="feed-heading-date">{{ todayLabel }}</span>
            <span>{{ displayRows.length }} 条</span>
          </div>
        </div>
        <template v-if="displayRows.length">
        <div class="hub-feed">
          <article
            v-for="row in pagedRows"
            :key="row.key"
            class="hub-row"
            :class="{ 'is-clickable': row.clickable }"
            @click="row.clickable && row.open?.()"
          >
            <div class="hub-row-body">
              <h2 class="hub-row-title">{{ row.title }}</h2>
              <p v-if="row.summary" class="hub-row-desc">{{ row.summary }}</p>
              <div class="hub-row-foot">
                <div class="hub-row-meta">
                  <span v-if="row.pinned" class="hub-pin">置顶</span>
                  <span class="hub-cat">{{ row.category }}</span>
                  <span v-if="row.source" class="hub-dot">·</span>
                  <span v-if="row.source" class="hub-source">{{ row.source }}</span>
                  <span v-if="row.meta" class="hub-dot">·</span>
                  <span v-if="row.meta">{{ row.meta }}</span>
                </div>
                <div v-if="row.toggleFav || (row.open && row.openLabel)" class="hub-row-actions">
                  <button
                    v-if="row.toggleFav"
                    type="button"
                    :class="{ 'is-on': row.faved }"
                    @click.stop="row.toggleFav()"
                  >{{ row.faved ? '已收藏' : '收藏' }}</button>
                  <button
                    v-if="row.open && row.openLabel"
                    type="button"
                    class="is-primary"
                    @click.stop="row.open()"
                  >{{ row.openLabel }}</button>
                </div>
              </div>
            </div>
            <div v-if="row.showThumb" class="hub-thumb" :class="`tone-${row.tone}`">
              <!-- 加载中/失败时露出分类字标，避免右侧出现一块空白灰块 -->
              <span class="hub-thumb-mark" aria-hidden="true">{{ row.thumb }}</span>
              <img
                v-if="row.image && !failedImages.has(row.image)"
                :src="row.image"
                :alt="row.title"
                loading="lazy"
                @error="markImageFailed(row.image)"
              />
            </div>
          </article>
        </div>
        <div v-if="displayRows.length > PAGE_SIZE" class="feed-pager">
          <el-pagination
            v-model:current-page="feedPage"
            :page-size="PAGE_SIZE"
            :total="displayRows.length"
            layout="prev, pager, next"
            small
          />
        </div>
        </template>
        <StuEmpty v-else :title="emptyTitle" :description="emptyDesc">
          <template #action>
            <StuButton variant="soft" size="sm" @click="switchTab('recommend')">看看资讯中心</StuButton>
          </template>
        </StuEmpty>
      </template>
      </section>
      </div>

      <aside v-if="showNewsChrome" class="rank-rail" aria-label="校园热榜">
        <div class="rank-head">
          <span class="rank-flame" aria-hidden="true">
            <svg viewBox="0 0 24 24" width="17" height="17" fill="currentColor">
              <path d="M13.5.67s.74 2.65.74 4.8c0 2.06-1.35 3.73-3.41 3.73-2.07 0-3.63-1.67-3.63-3.73l.03-.36C5.21 7.51 4 10.62 4 14c0 4.42 3.58 8 8 8s8-3.58 8-8C20 8.61 17.41 3.8 13.5.67zM11.71 19c-1.78 0-3.22-1.4-3.22-3.14 0-1.62 1.05-2.76 2.81-3.12 1.77-.36 3.6-1.21 4.62-2.58.39 1.29.59 2.65.59 4.04 0 2.65-2.15 4.8-4.8 4.8z" />
            </svg>
          </span>
          <b>校园热榜</b>
          <button type="button" class="rank-shuffle" @click="shuffleRank">
            <svg viewBox="0 0 24 24" width="13" height="13" fill="currentColor" aria-hidden="true">
              <path d="M12 6v3l4-4-4-4v3c-4.42 0-8 3.58-8 8 0 1.57.46 3.03 1.24 4.26L6.7 14.8c-.45-.83-.7-1.79-.7-2.8 0-3.31 2.69-6 6-6zm6.76 1.74L17.3 9.2c.44.84.7 1.79.7 2.8 0 3.31-2.69 6-6 6v-3l-4 4 4 4v-3c4.42 0 8-3.58 8-8 0-1.57-.46-3.03-1.24-4.26z" />
            </svg>
            换一换
          </button>
        </div>
        <ol v-if="rankRows.length" class="rank-list">
          <li v-for="(row, i) in rankRows" :key="row.key">
            <button type="button" class="rank-row" @click="row.open?.()">
              <span class="rank-no" :class="{ 'is-top': i === 0 }">
                <template v-if="i === 0">↑</template>
                <template v-else>{{ i + 1 }}</template>
              </span>
              <span class="rank-title">{{ row.title }}</span>
              <em v-if="i > 0 && i < 5 && row.category === '通知公告'" class="rank-tag is-hot">热</em>
              <em v-else-if="i > 0 && isFreshRow(row)" class="rank-tag is-new">新</em>
            </button>
          </li>
        </ol>
        <p v-else class="rank-empty">{{ loadingNews ? '正在加载热榜…' : '暂无热榜数据' }}</p>
        <p class="rank-note">按栏目重要度与发布时间排序，通知公告优先</p>
      </aside>
    </div>

    <ArticleReader ref="readerRef" />

    <!-- 社区帖子详情：评论 / 点赞 / 关注复用移动端同一套组件 -->
    <PostDetailPage
      v-if="detailPostId"
      :post-id="detailPostId"
      :focus-comment="focusCommunityComment"
      @closed="detailPostId = 0; focusCommunityComment = false"
      @updated="onCommunityPostUpdated"
      @deleted="onCommunityPostDeleted"
    />

    <!-- 社区互动消息（赞 / 收藏 / 评论 / 新粉丝）：从消息页迁入，统一由交流社区承接 -->
    <CommunityInteractions
      v-model="interactionsOpen"
      @open-post="onInteractionPost"
      @read="forumUnread = 0"
    />

    <!-- 知识库类学习资源没有外链：用详情弹窗承接「查看」 -->
    <el-dialog
      :model-value="!!resourceDetail"
      class="stu-hub-dialog"
      title="资源详情"
      width="480px"
      align-center
      @close="resourceDetail = null"
    >
      <div v-if="resourceDetail" class="res-detail">
        <span v-if="resourceDetail.category" class="res-detail-cat">{{ resourceDetail.category }}</span>
        <h3 class="res-detail-title">{{ resourceDetail.title }}</h3>
        <p class="res-detail-body">{{ resourceDetail.summary || '暂无更多说明' }}</p>
      </div>
    </el-dialog>

    <el-dialog
      v-model="composeOpen"
      class="xh-compose-dialog"
      :show-close="false"
      width="860px"
      align-center
      destroy-on-close
    >
      <div class="xh-compose">
        <header class="xh-head">
          <div class="xh-head-main">
            <span class="xh-head-icon">
              <el-icon :size="20"><EditPen /></el-icon>
            </span>
            <div class="xh-head-text">
              <span class="xh-title">发布笔记</span>
              <span class="xh-subtitle">记录学习与生活，让同学看到你的此刻</span>
            </div>
          </div>
          <button type="button" class="xh-close" aria-label="关闭" @click="composeOpen = false">×</button>
        </header>

        <!-- 左：图片上传（第一张为封面） -->
        <div class="xh-media" :class="{ 'is-empty': !postForm.images.length }">
          <div class="xh-img-grid" :class="{ 'is-empty': !postForm.images.length }">
            <div
              v-for="(img, i) in postForm.images"
              :key="img + i"
              class="xh-img"
              :class="{
                'is-cover': i === 0,
                'is-dragging': dragIndex === i,
                'is-drop': dropIndex === i && dragIndex !== i,
              }"
              draggable="true"
              @dragstart="onImageDragStart(i, $event)"
              @dragover.prevent="onImageDragOver(i)"
              @dragleave="onImageDragLeave(i)"
              @drop.prevent="onImageDrop(i)"
              @dragend="onImageDragEnd"
            >
              <img :src="img" alt="" />
              <span v-if="i === 0" class="xh-img-cover">封面</span>
              <button type="button" class="xh-img-del" aria-label="移除图片" @click.stop="removeImage(i)">×</button>
              <div class="xh-img-move">
                <button
                  type="button"
                  :disabled="i === 0"
                  aria-label="图片前移"
                  @click.stop="moveImage(i, -1)"
                >‹</button>
                <button
                  type="button"
                  :disabled="i === postForm.images.length - 1"
                  aria-label="图片后移"
                  @click.stop="moveImage(i, 1)"
                >›</button>
              </div>
            </div>
            <button
              v-if="postForm.images.length < 9"
              type="button"
              class="xh-upload"
              :disabled="uploading"
              @click="pickImages"
            >
              <el-icon :size="26"><Plus /></el-icon>
              <span>{{ uploading ? `上传中 ${uploadProgress}` : '上传图片' }}</span>
              <em>{{ postForm.images.length }}/9</em>
            </button>
          </div>
          <p class="xh-media-tip">拖动图片可调整顺序 · 第一张作为封面 · 最多 9 张</p>
          <input ref="imageInputRef" type="file" accept="image/*" multiple hidden @change="onImagesPicked" />
        </div>

        <!-- 右：标题 / 正文 / 发布到 / 类型 -->
        <div class="xh-form">
          <input
            v-model="postForm.title"
            class="xh-input-title"
            maxlength="40"
            placeholder="添加标题"
          />
          <textarea
            v-model="postForm.content"
            class="xh-input-content"
            maxlength="2000"
            placeholder="分享你的学习、生活或想法…"
          ></textarea>

          <div class="xh-field">
            <span class="xh-label">发布到</span>
            <el-select v-model="postForm.circle_id" placeholder="全校广场" style="width: 190px">
              <el-option :value="null" label="全校广场" />
              <el-option v-for="c in circles" :key="c.id" :label="c.name" :value="c.id" />
            </el-select>
          </div>

          <div class="xh-field">
            <span class="xh-label">封面文字</span>
            <el-input
              v-model="postForm.cover_text"
              maxlength="56"
              show-word-limit
              placeholder="无图时显示在封面上的话，留空自动取正文第一段"
              style="flex: 1"
            />
          </div>

          <div class="xh-actions">
            <span class="xh-count">{{ postForm.content.length }}/2000</span>
            <button type="button" class="xh-publish" :disabled="publishing" @click="publish">
              {{ publishing ? '发布中…' : '发布' }}
            </button>
          </div>
        </div>
      </div>
    </el-dialog>

    <el-dialog v-model="circlePanelOpen" class="stu-hub-dialog" title="圈子" width="520px">
      <div class="circle-panel">
        <section class="circle-group">
          <h4>我的圈子</h4>
          <div class="circle-choice" :class="{ 'is-active': activeCircleId === null }">
            <button type="button" class="circle-choice-main" @click="chooseCircle(null)">
              <span class="circle-glyph">广</span>
              <span class="circle-text"><b>全校广场</b><em>所有公开动态</em></span>
            </button>
            <span v-if="activeCircleId === null" class="circle-current">当前</span>
          </div>
          <div
            v-for="c in myCircles"
            :key="c.id"
            class="circle-choice"
            :class="{ 'is-active': activeCircleId === c.id }"
          >
            <button type="button" class="circle-choice-main" @click="chooseCircle(c.id)">
              <span class="circle-glyph">{{ c.name.slice(0, 1) }}</span>
              <span class="circle-text"><b>{{ c.name }}</b><em>{{ c.member_count }} 人 · {{ c.category }}</em></span>
            </button>
            <span v-if="activeCircleId === c.id" class="circle-current">当前</span>
            <button v-else-if="!c.is_owner" type="button" class="circle-leave" @click="leaveCircleAction(c)">退出</button>
          </div>
          <p v-if="!myCircles.length" class="circle-quiet">还没有加入圈子，可以在下面发现一个。</p>
        </section>

        <section v-if="discoverCircles.length" class="circle-group">
          <h4>发现圈子</h4>
          <div v-for="c in discoverCircles" :key="c.id" class="circle-choice">
            <div class="circle-choice-main is-static">
              <span class="circle-glyph">{{ c.name.slice(0, 1) }}</span>
              <span class="circle-text"><b>{{ c.name }}</b><em>{{ c.description || `${c.member_count} 人 · ${c.category}` }}</em></span>
            </div>
            <button type="button" class="circle-join" @click="joinCircleAction(c)">加入</button>
          </div>
        </section>
      </div>
      <template #footer>
        <el-button @click="circleCreateOpen = true">创建圈子</el-button>
        <el-button type="primary" @click="circlePanelOpen = false">完成</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="circleCreateOpen" class="stu-hub-dialog" title="创建学习圈子" width="440px">
      <el-form label-width="76px">
        <el-form-item label="圈子名称"><el-input v-model="circleForm.name" maxlength="30" /></el-form-item>
        <el-form-item label="分类">
          <el-select v-model="circleForm.category" style="width: 100%">
            <el-option label="学习" value="学习" />
            <el-option label="考研" value="考研" />
            <el-option label="竞赛" value="竞赛" />
            <el-option label="打卡" value="打卡" />
            <el-option label="其他" value="其他" />
            <el-option label="自定义" value="自定义" />
          </el-select>
          <el-input
            v-if="circleForm.category === '自定义'"
            v-model="circleForm.customCategory"
            maxlength="20"
            placeholder="输入自定义分类，例如 摄影 / 编程"
            style="margin-top: 8px"
          />
        </el-form-item>
        <el-form-item label="简介"><el-input v-model="circleForm.description" type="textarea" :rows="3" maxlength="300" show-word-limit /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="circleCreateOpen = false">取消</el-button>
        <el-button type="primary" :loading="circleSaving" @click="submitCircle">创建</el-button>
      </template>
    </el-dialog>

    <!-- 外部平台：手动补录学习记录 -->
    <el-dialog v-model="recordVisible" class="stu-hub-dialog" title="补录学习记录" width="440px">
      <el-form label-width="76px">
        <el-form-item label="平台" required>
          <el-select v-model="recordForm.platform_id" placeholder="选择平台" style="width: 100%">
            <el-option v-for="p in platforms" :key="p.id" :label="p.name" :value="p.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="日期">
          <el-input v-model="recordForm.study_date" type="date" />
        </el-form-item>
        <el-form-item label="时长" required>
          <el-input-number v-model="recordForm.minutes" :min="1" :max="600" style="width: 140px" />
          <span class="record-unit">分钟</span>
        </el-form-item>
        <el-form-item label="内容">
          <el-input v-model="recordForm.title" maxlength="80" placeholder="如：线代第 3 章 / 四级听力 2 篇" />
        </el-form-item>
        <el-form-item label="标签">
          <el-input v-model="recordForm.tag" maxlength="30" placeholder="如：数学 / 英语" />
        </el-form-item>
      </el-form>
      <p class="record-hint">补录只记录时长与内容，不会同步平台账号；最终学习数据以平台为准。</p>
      <template #footer>
        <el-button @click="recordVisible = false">取消</el-button>
        <el-button type="primary" :loading="recordSaving" @click="submitRecord">保存补录</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Bell, ChatDotRound, ArrowDown, EditPen, Plus, Pointer, Search } from '@element-plus/icons-vue'
import type { ImpressionItem } from '@/types'
import SearchAssistPanel from '@/components/common/SearchAssistPanel.vue'
import { useSearchHistory } from '@/composables/useSearchHistory'
import { getImpression } from '@/api/campus'
import {
  addFavorite, getFavorites, getFeeds, getRecommend, getStudyResources, removeFavorite,
  type Favorite, type FeedItem, type RecommendItem, type StudyResource,
} from '@/api/resources'
import { getPlatforms, type ExternalPlatform } from '@/api/platform'
import { createStudySession } from '@/api/studyRoom'
import {
  createCircle, createPost, getCircles, getPosts, joinCircle, leaveCircle, toggleLike,
  type CommunityCircle, type CommunityPost,
} from '@/api/community'
import { isGuestMode } from '@/utils/guest'
import { promptLogin } from '@/utils/loginGate'
import { useAuthStore } from '@/stores/auth'
import {
  communityCoverImage, communityCoverText, communityCoverTone,
} from '@/utils/communityCover'
import { uploadFile } from '@/api/upload'
import { useResponsive } from '@/composables/useResponsive'
import { useSiteConfig } from '@/composables/useSiteConfig'
import { useUnreadSummary } from '@/composables/useUnreadSummary'
import StuButton from '@/components/student/ui/StuButton.vue'
import StuEmpty from '@/components/student/ui/StuEmpty.vue'
import ArticleReader from '@/components/campus/ArticleReader.vue'
import PostDetailPage from '@/components/community/PostDetailPage.vue'
import CommunityInteractions from '@/components/community/CommunityInteractions.vue'

type TabKey = 'recommend' | 'resources' | 'community' | 'notice' | 'teaching'
type ResourceFilter = 'all' | 'recommend' | 'study' | 'platform' | 'feed' | 'fav'

interface HubRow {
  key: string
  title: string
  category: string
  summary?: string | null
  meta?: string
  source: string
  /** 资讯来源代码（jwc_tzgg 等），焦点区固定池按它筛选页签 */
  sourceKey?: string
  thumb: string
  tone: number
  image?: string | null
  showThumb?: boolean
  clickable?: boolean
  pinned?: boolean
  faved?: boolean
  toggleFav?: () => void
  open?: () => void
  openLabel?: string
}

const tabs: { key: TabKey; label: string }[] = [
  { key: 'recommend', label: '推荐' },
  { key: 'resources', label: '学习资源' },
  { key: 'notice', label: '通知公告' },
  { key: 'teaching', label: '教学动态' },
]
const resourceFilters: { key: ResourceFilter; label: string }[] = [
  { key: 'all', label: '全部' },
  { key: 'recommend', label: '为你推荐' },
  { key: 'study', label: '课程资料' },
  { key: 'platform', label: '外部平台' },
  { key: 'feed', label: '时政资讯' },
  { key: 'fav', label: '我的收藏' },
]

const NEWS_SOURCE: Record<string, { label: string; short: string; tone: number }> = {
  jwc_jxdt: { label: '教学动态', short: '教', tone: 0 },
  jwc_tzgg: { label: '通知公告', short: '通', tone: 3 },
  jwc_gjxx: { label: '高教信息', short: '高', tone: 1 },
  jwc_jxjs: { label: '教学建设', short: '建', tone: 2 },
  college_news: { label: '学院动态', short: '院', tone: 4 },
  jwc_entries: { label: '系统入口', short: '入', tone: 1 },
}

const router = useRouter()
const route = useRoute()
const { isMobile } = useResponsive()
const { siteMascot } = useSiteConfig()

/** 资讯开放口径：学生须已绑定学校，企业须已有企业名 + 官网；其余（校外人员/未绑单位）不开放资讯 */
const authStore = useAuthStore()
const hasUnit = computed(() => {
  const u = authStore.user
  if (!u) return false
  if (u.role === 'enterprise') return !!(u.company_name && u.website_url)
  return !!u.school_id
})

/** /student/community 独立页：只渲染社区视图，不展示校园资讯页签 */
const props = withDefaults(defineProps<{ communityOnly?: boolean }>(), { communityOnly: false })

const tab = ref<TabKey>(props.communityOnly ? 'community' : 'recommend')
const keyword = ref('')
// 顶栏全局搜索落到本页：?q= 直接作为当前分类的过滤词
watch(
  () => (typeof route.query.q === 'string' ? route.query.q : ''),
  (q) => { keyword.value = q },
  { immediate: true },
)

/* 搜索建议：最近搜索 + 当前资讯里的热门标题 */
const {
  items: hubHistory,
  add: addHubHistory,
  remove: removeHubHistory,
  clear: clearHubHistory,
} = useSearchHistory('campus-hub')
const hubAssistOpen = ref(false)
const hubSearchRecommendations = computed(() => {
  const rows = news.value.slice(0, 4).map((n, i) => ({
    id: `news-${i}`,
    title: n.title,
    subtitle: '资讯中心',
    icon: '讯',
  }))
  if (rows.length) return rows
  return [
    { id: 'holiday', title: '放假安排', subtitle: '校历与假期通知', icon: '假' },
    { id: 'scholarship', title: '奖学金', subtitle: '评奖评优与公示', icon: '奖' },
    { id: 'lecture', title: '讲座活动', subtitle: '本周校园活动', icon: '讲' },
    { id: 'lost', title: '失物招领', subtitle: '社区失物 / 招领', icon: '失' },
  ]
})
function submitHubSearch() {
  addHubHistory(keyword.value)
  hubAssistOpen.value = false
}
function pickHubSearch(word: string) {
  keyword.value = word
  addHubHistory(word)
  hubAssistOpen.value = false
}
function closeHubAssist() {
  window.setTimeout(() => { hubAssistOpen.value = false }, 120)
}
const refreshing = ref(false)
const loadingNews = ref(false)
const loadingResources = ref(false)
const loadingCommunity = ref(false)
const resourcesLoaded = ref(false)
const communityLoaded = ref(false)

const news = ref<ImpressionItem[]>([])
const failedImages = ref<Set<string>>(new Set())
const recommendations = ref<RecommendItem[]>([])
const studyResources = ref<StudyResource[]>([])
const platforms = ref<ExternalPlatform[]>([])
const recordVisible = ref(false)
const recordSaving = ref(false)
const recordForm = ref({
  platform_id: null as number | null,
  study_date: new Date().toLocaleDateString('en-CA'),
  minutes: 25,
  title: '',
  tag: '',
})
const feeds = ref<FeedItem[]>([])
const favorites = ref<Favorite[]>([])
const favMap = ref<Record<string, number>>({})
const resourceFilter = ref<ResourceFilter>('all')

const posts = ref<CommunityPost[]>([])
/** 社区帖子详情（复用移动端同一套详情/评论/点赞组件） */
const detailPostId = ref(0)
/** 互动消息抽屉：从消息页迁入，统一挂在交流社区 */
const interactionsOpen = ref(false)
const { forum: forumUnread } = useUnreadSummary()
/** 从卡片的「评论」进来时，详情打开后自动聚焦底部评论框 */
const focusCommunityComment = ref(false)
const circles = ref<CommunityCircle[]>([])
const activeCircleId = ref<number | null>(null)
const composeOpen = ref(false)
const publishing = ref(false)
const postForm = ref({
  title: '',
  content: '',
  category: '分享',
  cover_text: '',
  circle_id: null as number | null,
  images: [] as string[],
})
const imageInputRef = ref<HTMLInputElement | null>(null)
const uploading = ref(false)
/** 多图上传进度：如 2/5，避免只显示一个「上传中…」不知道卡在哪 */
const uploadProgress = ref('')
/** 图片拖动排序：dragIndex 是拖起的那张，dropIndex 是当前悬停的目标位 */
const dragIndex = ref(-1)
const dropIndex = ref(-1)
const circlePanelOpen = ref(false)
const circleCreateOpen = ref(false)
const circleSaving = ref(false)
const circleForm = ref({ name: '', description: '', category: '学习', customCategory: '' })

const readerRef = ref<InstanceType<typeof ArticleReader> | null>(null)
/** 无外链的学习资源：用详情弹窗展示标题/分类/摘要，避免「查看 →」点了没反应 */
const resourceDetail = ref<{ title: string; category?: string; summary?: string } | null>(null)

const activeCircle = computed(() => circles.value.find((c) => c.id === activeCircleId.value) || null)
const activeCircleName = computed(() => activeCircle.value?.name || '全校广场')
/** 学生圈子（学习/打卡/提问/分享/求助及自建）：页面顶部用它们作为入口 */
const studentCircles = computed(() => circles.value.filter((c) => !c.is_media))
/** 圆圈切换按钮：在全校广场下按分类筛选时，把分类一起显示出来 */
const circleButtonLabel = computed(() => activeCircleName.value)
const myCircles = computed(() => circles.value.filter((c) => c.joined || c.is_owner))
const discoverCircles = computed(() => circles.value.filter((c) => !c.joined && !c.is_owner))
const tabLoading = computed(() => {
  if (tab.value === 'resources') return loadingResources.value
  if (tab.value === 'community') return loadingCommunity.value
  return loadingNews.value
})
const searchPlaceholder = computed(() => {
  if (tab.value === 'resources') return '搜索课程、资料或时政资讯'
  if (tab.value === 'community') return '搜索社区动态'
  return '搜索资讯中心'
})

function formatDate(t?: string | null) { return t ? String(t).slice(0, 10) : '' }
function firstChar(text?: string | null) { return (text || '讯').trim().slice(0, 1) }
function toneOf(text?: string | null) {
  const s = text || ''
  let n = 0
  for (let i = 0; i < s.length; i++) n = (n + s.charCodeAt(i)) % 5
  return n
}
function markImageFailed(url: string) {
  const next = new Set(failedImages.value)
  next.add(url)
  failedImages.value = next
}
function sourceMeta(source: string) {
  return NEWS_SOURCE[source] || { label: '资讯中心', short: '讯', tone: 1 }
}
const newsDedup = computed(() => {
  const seen = new Set<string>()
  return [...news.value]
    .sort((a, b) => (b.date ? Date.parse(b.date) : 0) - (a.date ? Date.parse(a.date) : 0))
    .filter((item) => {
      if (!item.url || seen.has(item.title)) return false
      seen.add(item.title)
      return true
    })
})

/** 全部资讯（推荐池）：焦点区固定用它，不随下方页签 / 搜索变化 */
const allNewsRows = computed<HubRow[]>(() =>
  newsDedup.value.map((item) => {
    const meta = sourceMeta(item.source)
    return {
      key: `news-${item.url}`,
      title: item.title,
      category: meta.label,
      meta: formatDate(item.date),
      source: '',
      sourceKey: item.source,
      thumb: meta.short,
      tone: meta.tone,
      image: item.image_url,
      showThumb: !!item.image_url,
      clickable: true,
      open: () => openNews(item),
    }
  })
)

const currentRows = computed<HubRow[]>(() => {
  if (tab.value === 'resources') return resourceRows.value
  if (tab.value === 'community') return []

  const source = tab.value === 'notice' ? 'jwc_tzgg' : tab.value === 'teaching' ? 'jwc_jxdt' : null
  const kw = keyword.value.trim().toLowerCase()
  return allNewsRows.value
    .filter((row) => !source || row.sourceKey === source)
    .filter((row) => !kw || row.title.toLowerCase().includes(kw))
})

const baseResourceRows = computed<HubRow[]>(() => {
  const recs: HubRow[] = recommendations.value.map((r) => {
    const category = r.category || categoryLabel(r.item_type)
    return {
      key: `reco-${r.item_type}-${r.item_id}`,
      title: r.title,
      category,
      summary: r.summary || r.reason,
      meta: r.source || 'AI 推荐',
      source: r.source || '校园知识库',
      thumb: firstChar(category),
      tone: toneOf(category),
      showThumb: true,
      clickable: true,
      faved: isFaved(r.item_type, r.item_id),
      toggleFav: () => void toggleFavoriteItem(r.item_type, r.item_id, {
        title: r.title, category: r.category, summary: r.summary, link: r.link,
      }),
      open: () => openResource(r.link, { title: r.title, category, summary: r.summary || r.reason || undefined }),
      openLabel: '查看 →',
    }
  })
  const study: HubRow[] = studyResources.value.map((r) => ({
    key: `study-${r.id}`,
    title: r.title,
    category: r.category,
    summary: r.description,
    meta: [studyTypeLabel(r.resource_type), r.course_id ? `课程 #${r.course_id}` : ''].filter(Boolean).join(' · '),
    source: '学习资源库',
    thumb: firstChar(r.category),
    tone: toneOf(r.category),
    image: r.cover_url,
    showThumb: true,
    clickable: true,
    faved: isFaved('study', r.id),
    toggleFav: () => void toggleFavoriteItem('study', r.id, {
      title: r.title, category: r.category, summary: r.description, link: r.file_url || r.link_url,
    }),
    open: () => openResource(r.file_url || r.link_url, { title: r.title, category: r.category, summary: r.description || undefined }),
    openLabel: '查看 →',
  }))
  const platformRows: HubRow[] = platforms.value.map((p) => ({
    key: `platform-${p.id}`,
    title: p.name,
    category: p.category,
    summary: p.description || '外部学习平台',
    meta: p.requires_login ? '需登录 · 新窗口打开' : '新窗口打开',
    source: '外部平台',
    thumb: firstChar(p.name),
    tone: toneOf(p.category),
    showThumb: true,
    clickable: true,
    open: () => window.open(p.deep_link, '_blank', 'noopener'),
    openLabel: '打开 →',
  }))
  const feedRows: HubRow[] = feeds.value.map((f) => {
    const category = f.source_name || f.source_type
    return {
      key: `feed-${f.id}`,
      title: f.title,
      category,
      summary: f.summary || f.author,
      meta: formatDate(f.published_at),
      source: f.author || '外部资讯',
      thumb: firstChar(category),
      tone: toneOf(category),
      showThumb: true,
      pinned: f.is_highlight,
      clickable: true,
      faved: isFaved(f.source_type, f.id),
      toggleFav: () => void toggleFavoriteItem(f.source_type, f.id, {
        title: f.title, category: f.source_name, summary: f.summary, link: f.link,
      }),
      open: () => openResource(f.link, { title: f.title, category, summary: f.summary || f.author || undefined }),
      openLabel: '原文 →',
    }
  })
  return [...recs, ...study, ...platformRows, ...feedRows]
})

const resourceRows = computed(() => {
  if (resourceFilter.value === 'fav') {
    const kw = keyword.value.trim().toLowerCase()
    return favorites.value
      .filter((f) => !kw || `${f.title} ${f.summary || ''}`.toLowerCase().includes(kw))
      .map<HubRow>((f) => ({
        key: `fav-${f.id}`,
        title: f.title,
        category: categoryLabel(f.item_type),
        summary: f.summary,
        meta: formatDate(f.created_at),
        source: '我的收藏',
        thumb: firstChar(categoryLabel(f.item_type)),
        tone: toneOf(categoryLabel(f.item_type)),
        showThumb: true,
        clickable: true,
        faved: true,
        toggleFav: () => void unfav(f),
        open: () => openResource(f.link, { title: f.title, category: categoryLabel(f.item_type), summary: f.summary || undefined }),
        openLabel: '查看 →',
      }))
  }

  const kind = resourceFilter.value === 'recommend'
    ? 'reco-'
    : resourceFilter.value === 'study'
      ? 'study-'
      : resourceFilter.value === 'platform'
        ? 'platform-'
        : resourceFilter.value === 'feed'
          ? 'feed-'
          : ''
  const kw = keyword.value.trim().toLowerCase()
  return baseResourceRows.value
    .filter((row) => !kind || row.key.startsWith(kind))
    .filter((row) => !kw || `${row.title} ${row.summary || ''} ${row.category}`.toLowerCase().includes(kw))
})

const communityRows = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return posts.value
    .filter((p) => !kw || `${p.title} ${p.content}`.toLowerCase().includes(kw))
})

const featureActionLabel = '阅读全文 →'

/** 焦点区固定展示「推荐」资讯池：无论下方切到哪个页签都不变 */
const featureItems = computed<HubRow[]>(() => {
  const rows = allNewsRows.value
  const imageLead = rows.find((row) => !!row.image)
  // 优先用有图稿做焦点主视觉，避免文字通知配一块大字占位
  if (imageLead && rows[0]?.key !== imageLead.key) {
    return [imageLead, ...rows.filter((row) => row.key !== imageLead.key)]
  }
  return rows
})
/** 焦点轮播：优先有图稿，最多 5 条，自动左右切换 */
const featureLeads = computed<HubRow[]>(() => {
  const withImage = featureItems.value.filter((row) => !!row.image)
  const rest = featureItems.value.filter((row) => !row.image)
  return [...withImage, ...rest].slice(0, 5)
})
/** 资讯右侧热榜只在校园资讯视图出现；独立社区页铺满整行 */
const showNewsChrome = computed(() => !props.communityOnly && tab.value !== 'community')

/**
 * 校园热榜：按栏目重要度排序（通知公告优先），同权重保持时间倒序；
 * 换一换只轮换起点，不重新排序，榜单顺序始终可解释。
 */
const RANK_SIZE = 9
const rankOffset = ref(0)
const rankPool = computed<HubRow[]>(() => {
  const weight: Record<string, number> = {
    jwc_tzgg: 4,
    jwc_jxdt: 3,
    college_news: 2,
    jwc_jxjs: 2,
    jwc_gjxx: 1,
  }
  return [...allNewsRows.value].sort(
    (a, b) => (weight[b.sourceKey || ''] || 0) - (weight[a.sourceKey || ''] || 0),
  )
})
const rankRows = computed<HubRow[]>(() => {
  const pool = rankPool.value
  if (!pool.length) return []
  const start = rankOffset.value % pool.length
  const size = Math.min(RANK_SIZE, pool.length)
  return Array.from({ length: size }, (_, i) => pool[(start + i) % pool.length])
})
function shuffleRank() {
  if (rankPool.value.length <= RANK_SIZE) return
  rankOffset.value = (rankOffset.value + RANK_SIZE) % rankPool.value.length
}
/** 三天内的稿子标「新」，和头条热榜的时效标签同义 */
function isFreshRow(row: HubRow) {
  if (!row.meta) return false
  const t = Date.parse(row.meta)
  if (Number.isNaN(t)) return false
  return Date.now() - t < 3 * 24 * 3600 * 1000
}

const highlightedKeys = computed(() =>
  new Set(featureLeads.value.map((row) => row.key))
)

const newsLoadedAt = ref<Date | null>(null)
const todayLabel = computed(() => {
  const d = newsLoadedAt.value || new Date()
  const week = ['日', '一', '二', '三', '四', '五', '六'][d.getDay()]
  return `${d.getMonth() + 1}月${d.getDate()}日 星期${week}`
})

// 顶部焦点区已经出现的内容不重复出现在下方信息流；条目不足四个时保留全部。
const displayRows = computed(() => {
  const rest = currentRows.value.filter((row) => !highlightedKeys.value.has(row.key))
  return rest.length ? rest : currentRows.value
})

/** 最新资讯每页 10 条；切分类 / 搜索 / 换筛选后回到第 1 页 */
const PAGE_SIZE = 10
const feedPage = ref(1)
const feedPageCount = computed(() => Math.max(1, Math.ceil(displayRows.value.length / PAGE_SIZE)))
const pagedRows = computed(() => {
  const start = (feedPage.value - 1) * PAGE_SIZE
  return displayRows.value.slice(start, start + PAGE_SIZE)
})
watch(displayRows, () => { feedPage.value = 1 })
watch(feedPageCount, (n) => {
  if (feedPage.value > n) feedPage.value = n
})
// 社区焦点稿点击后会滚动到信息流里的原帖，因此列表不能把焦点稿剔除
const displayCommunityRows = computed(() => communityRows.value)
/** 瀑布流分批渲染：首屏铺出已加载的全部动态（5 列整数倍），点「加载更多」再向后端要下一页 */
const COMMUNITY_PAGE_SIZE = 30
const communityShown = ref(COMMUNITY_PAGE_SIZE)
const visibleCommunityRows = computed(() =>
  displayCommunityRows.value.slice(0, communityShown.value)
)

/* 瀑布流用「多列 flex」而不是 CSS columns：
   columns 会按高度均衡，条目少时会只铺 3 列（智能体观察 6 条就是这个问题）；
   这里按列宽算出列数，再把卡片放进当前最矮的一列，保证每行铺满。 */
const waterfallRef = ref<HTMLElement | null>(null)
const waterfallCols = ref(5)
let waterfallObserver: ResizeObserver | null = null

/**
 * 社区分类行吸顶：滚动容器是页面根（.main-area 是 overflow:hidden），
 * sticky 生效后分类行顶边会与容器顶边重合，用这个判断是否处于吸顶状态，
 * 只在吸顶时加投影，避免顶部静止时凭空多一条阴影。
 */
const pageRootRef = ref<HTMLElement | null>(null)
const communitySubbarRef = ref<HTMLElement | null>(null)
const communitySubbarStuck = ref(false)
let stuckFrame = 0

function syncCommunityStuck() {
  if (stuckFrame) return
  stuckFrame = requestAnimationFrame(() => {
    stuckFrame = 0
    const root = pageRootRef.value
    const bar = communitySubbarRef.value
    if (!root || !bar) {
      communitySubbarStuck.value = false
      return
    }
    communitySubbarStuck.value =
      bar.getBoundingClientRect().top <= root.getBoundingClientRect().top + 1
  })
}
watch(tab, () => {
  void nextTick(syncCommunityStuck)
})

const communityColumns = computed(() => {
  const n = waterfallCols.value
  const cols = Array.from({ length: n }, () => [] as CommunityPost[])
  // 轮转分配：按顺序逐列轮流放入，保证每列卡片数相差不超过 1，每行铺满、末行左对齐规整
  visibleCommunityRows.value.forEach((p, i) => cols[i % n].push(p))
  return cols
})

function updateWaterfallCols() {
  // 桌面整体缩放：布局始终保持 5 列，窗口变窄时由外层等比缩小，不重排列数
  waterfallCols.value = 5
}

watch(waterfallRef, (el) => {
  waterfallObserver?.disconnect()
  if (el) {
    waterfallObserver = new ResizeObserver(updateWaterfallCols)
    waterfallObserver.observe(el)
    updateWaterfallCols()
  }
})
onUnmounted(() => {
  waterfallObserver?.disconnect()
  if (stuckFrame) cancelAnimationFrame(stuckFrame)
})
watch([keyword, activeCircleId], () => {
  communityShown.value = COMMUNITY_PAGE_SIZE
})

/**
 * 社区搜索：输入框一边本地即时过滤，一边把 q 交给服务端（否则只搜得到已加载的 30 条）。
 * 同时把关键词写回地址栏，切页签/刷新/从顶栏再次搜索都不丢。
 */
let communitySearchTimer: number | null = null
watch(keyword, (value) => {
  const q = value.trim()
  const current = typeof route.query.q === 'string' ? route.query.q : ''
  if ((tab.value === 'community' || props.communityOnly) && q !== current) {
    const query = { ...route.query }
    if (q) query.q = q
    else delete query.q
    void router.replace({ path: route.path, query })
  }
  if (tab.value !== 'community' && !props.communityOnly) return
  if (communitySearchTimer) window.clearTimeout(communitySearchTimer)
  communitySearchTimer = window.setTimeout(() => {
    if (communityLoaded.value) void fetchPosts()
  }, 300)
})
onUnmounted(() => {
  if (communitySearchTimer) window.clearTimeout(communitySearchTimer)
})

const emptyTitle = computed(() => {
  if (!hasUnit.value) return '暂未开放资讯'
  if (tab.value === 'resources') return resourceFilter.value === 'fav' ? '还没有收藏' : '暂时没有内容'
  if (tab.value === 'notice') return '暂无通知公告'
  if (tab.value === 'teaching') return '暂无教学动态'
  return '暂时没有更新'
})
const emptyDesc = computed(() => {
  if (!hasUnit.value) return '完善所属单位信息后，即可查看对应单位的资讯。'
  if (tab.value === 'resources') return '收藏一些学习内容，或换个分类看看。'
  if (tab.value === 'notice') return '教务处发布通知后会显示在这里。'
  if (tab.value === 'teaching') return '教务处发布教学动态后会显示在这里。'
  return '校站还没有发布新的内容，稍后再来看看。'
})

function categoryLabel(type: string) {
  return ({
    knowledge: '学习资源', announcement: '校园公告', community: '社区热帖', campus: '校园信息',
    papers: 'AI 论文', news: '时政要闻', opensource: '开源项目', study: '课程资料',
  } as Record<string, string>)[type] || type
}
function studyTypeLabel(t: string) {
  return ({ course: '课程', document: '文档', video: '视频', link: '外链' } as Record<string, string>)[t] || t
}
function openLink(link?: string | null) { if (link) window.open(link, '_blank', 'noopener,noreferrer') }
/** 有链接直接跳转；知识库类条目没有链接时，用弹窗展示可读内容 */
function openResource(link: string | null | undefined, detail: { title: string; category?: string; summary?: string }) {
  if (link) { openLink(link); return }
  resourceDetail.value = detail
}
function isFaved(itemType: string, itemId: number) { return !!favMap.value[`${itemType}:${itemId}`] }

function openNews(item: ImpressionItem) {
  if (!item.url) return
  if (isGuestMode()) {
    void promptLogin('阅读资讯全文')
    return
  }
  readerRef.value?.open(item.url, item.title)
}

async function loadFavorites() {
  try {
    favorites.value = await getFavorites()
    favMap.value = {}
    for (const f of favorites.value) favMap.value[`${f.item_type}:${f.item_id}`] = f.id
  } catch { favorites.value = [] }
}

async function toggleFavoriteItem(
  itemType: string,
  itemId: number,
  payload: { title: string; category?: string | null; summary?: string | null; link?: string | null },
) {
  const key = `${itemType}:${itemId}`
  try {
    if (favMap.value[key]) await removeFavorite(favMap.value[key])
    else await addFavorite({ item_type: itemType, item_id: itemId, ...payload })
    await loadFavorites()
  } catch { ElMessage.error('操作失败') }
}
async function unfav(f: Favorite) {
  try { await removeFavorite(f.id); await loadFavorites() } catch { ElMessage.error('操作失败') }
}

async function loadNews() {
  loadingNews.value = true
  if (!hasUnit.value) { news.value = []; loadingNews.value = false; return }
  try {
    news.value = await getImpression()
    newsLoadedAt.value = new Date()
  } catch { news.value = [] } finally { loadingNews.value = false }
}
async function loadResources() {
  loadingResources.value = true
  if (!hasUnit.value) {
    recommendations.value = []; studyResources.value = []; feeds.value = []; platforms.value = []
    loadingResources.value = false; resourcesLoaded.value = true
    return
  }
  try {
    const [recs, study, feedList, platformList] = await Promise.all([
      getRecommend(12).catch(() => [] as RecommendItem[]),
      getStudyResources().catch(() => [] as StudyResource[]),
      getFeeds({ limit: 30 }).catch(() => [] as FeedItem[]),
      getPlatforms().catch(() => [] as ExternalPlatform[]),
    ])
    recommendations.value = recs
    studyResources.value = study
    feeds.value = feedList
    platforms.value = platformList
    await loadFavorites()
  } finally {
    loadingResources.value = false
    resourcesLoaded.value = true
  }
}
async function loadCircles() {
  try { circles.value = await getCircles() } catch { circles.value = [] }
}

function platformCategoryLabel(category: string) {
  const map: Record<string, string> = {
    mooc: '慕课', coding: '算法', english: '英语', exam: '考试', task: '待办', other: '平台',
  }
  return map[category] || '平台'
}
function openPlatform(platform: ExternalPlatform) {
  window.open(platform.deep_link, '_blank', 'noopener')
}
async function submitRecord() {
  const form = recordForm.value
  if (!form.platform_id) {
    ElMessage.warning('请选择平台')
    return
  }
  recordSaving.value = true
  try {
    await createStudySession({
      mode: 'focus',
      task_title: form.title.trim() || null,
      planned_minutes: Math.max(1, form.minutes),
      actual_minutes: Math.max(1, form.minutes),
      completed: true,
      study_date: form.study_date,
      source: 'external',
      platform_id: form.platform_id,
      tag: form.tag.trim() || null,
    })
    ElMessage.success('学习记录已补录，可在学习周报查看')
    recordVisible.value = false
    form.title = ''
    form.tag = ''
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '补录失败')
  } finally {
    recordSaving.value = false
  }
}
async function fetchPosts(page = 1, append = false) {
  try {
    const data = await getPosts({
      circle_id: activeCircleId.value ?? undefined,
      q: keyword.value.trim() || undefined,
      page,
      page_size: 30,
    })
    posts.value = append ? [...posts.value, ...data] : data
    communityPage.value = page
    communityHasMore.value = data.length >= 30
  } catch {
    if (!append) posts.value = []
    communityHasMore.value = false
  }
}

const communityPage = ref(1)
const communityHasMore = ref(true)
const communityLoadingMore = ref(false)

/** 瀑布流「加载更多」：当前已取回的都展示了，就再向服务端要下一页 */
async function loadMoreCommunity() {
  if (communityLoadingMore.value) return
  const next = communityShown.value + COMMUNITY_PAGE_SIZE
  if (next > posts.value.length && communityHasMore.value) {
    communityLoadingMore.value = true
    try {
      await fetchPosts(communityPage.value + 1, true)
    } finally {
      communityLoadingMore.value = false
    }
  }
  communityShown.value = next
}
async function loadCommunity() {
  loadingCommunity.value = true
  try {
    await loadCircles()
    await fetchPosts()
  } finally {
    loadingCommunity.value = false
    communityLoaded.value = true
  }
}

function ensureLoaded(key: TabKey) {
  if (key === 'resources' && !resourcesLoaded.value) void loadResources()
  if (key === 'community' && !communityLoaded.value) void loadCommunity()
}
function switchTab(key: TabKey) {
  tab.value = key
  ensureLoaded(key)
  const q = keyword.value.trim()
  void router.replace({ path: '/student/news', query: { tab: key, ...(q ? { q } : {}) } })
}
async function refreshCurrent() {
  refreshing.value = true
  try {
    if (tab.value === 'resources') await loadResources()
    else if (tab.value === 'community') await loadCommunity()
    else await loadNews()
  } finally { refreshing.value = false }
}

async function onCircleCommand(cmd: number | string) {
  if (cmd === 'discover') {
    circlePanelOpen.value = true
    return
  }
  const id = Number(cmd)
  if (!id) {
    await chooseCircle(null)
    return
  }
  const circle = circles.value.find((c) => c.id === id)
  if (!circle) return
  if (circle.joined || circle.is_owner) await chooseCircle(id)
  else await joinCircleAction(circle)
}

/** 顶部圈子胶囊：全部 = 广场；学生圈直接进入（未加入先自动加入） */
/** 分类胶囊区内鼠标拖拽横滑 */
const catsDrag = { down: false, startX: 0, startScroll: 0, moved: false }
function onCatsDragDown(e: PointerEvent) {
  const el = e.currentTarget as HTMLElement
  catsDrag.down = true
  catsDrag.startX = e.pageX
  catsDrag.startScroll = el.scrollLeft
  catsDrag.moved = false
}
function onCatsDragMove(e: PointerEvent) {
  if (!catsDrag.down) return
  const el = e.currentTarget as HTMLElement
  const dx = e.pageX - catsDrag.startX
  if (Math.abs(dx) > 4) catsDrag.moved = true
  el.scrollLeft = catsDrag.startScroll - dx
}
function onCatsDragEnd() { catsDrag.down = false }
/** 拖拽后抑制误触点击分类 */
function onCatsClick(e: MouseEvent, circle: CommunityCircle | null) {
  if (catsDrag.moved) { e.preventDefault(); e.stopPropagation(); catsDrag.moved = false; return }
  onCircleChip(circle)
}

async function onCircleChip(circle: CommunityCircle | null) {
  if (!circle) {
    await chooseCircle(null)
    return
  }
  if (circle.joined || circle.is_owner) await chooseCircle(circle.id)
  else await joinCircleAction(circle)
}

async function chooseCircle(id: number | null) {
  activeCircleId.value = id
  circlePanelOpen.value = false
  loadingCommunity.value = true
  try { await fetchPosts() } finally { loadingCommunity.value = false }
}

async function joinCircleAction(c: CommunityCircle) {
  try {
    const updated = await joinCircle(c.id)
    Object.assign(c, updated)
    ElMessage.success(`已加入「${c.name}」`)
    await chooseCircle(c.id)
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '加入失败')
  }
}

async function leaveCircleAction(c: CommunityCircle) {
  try {
    const updated = await leaveCircle(c.id)
    Object.assign(c, updated)
    if (activeCircleId.value === c.id) await chooseCircle(null)
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '退出失败')
  }
}

async function submitCircle() {
  if (circleForm.value.name.trim().length < 2) {
    ElMessage.warning('圈子名称至少 2 个字')
    return
  }
  const category = circleForm.value.category === '自定义'
    ? circleForm.value.customCategory.trim()
    : circleForm.value.category
  if (!category) {
    ElMessage.warning('请填写自定义分类')
    return
  }
  circleSaving.value = true
  try {
    const c = await createCircle({
      name: circleForm.value.name.trim(),
      description: circleForm.value.description.trim() || null,
      category,
    })
    circles.value.unshift(c)
    circleCreateOpen.value = false
    circleForm.value = { name: '', description: '', category: '学习', customCategory: '' }
    ElMessage.success('圈子已创建')
    await chooseCircle(c.id)
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '创建失败')
  } finally { circleSaving.value = false }
}

function openCompose() {
  postForm.value = {
    title: '',
    content: '',
    category: '分享',
    cover_text: '',
    circle_id: activeCircleId.value,
    images: [],
  }
  composeOpen.value = true
}

function pickImages() {
  imageInputRef.value?.click()
}

async function onImagesPicked(e: Event) {
  const input = e.target as HTMLInputElement
  const files = Array.from(input.files || [])
  input.value = ''
  if (!files.length) return
  const picked = files
    .filter((file) => file.type.startsWith('image/'))
    .slice(0, 9 - postForm.value.images.length)
  if (!picked.length) return
  uploading.value = true
  try {
    for (let i = 0; i < picked.length; i++) {
      uploadProgress.value = `${i + 1}/${picked.length}`
      const res = await uploadFile(picked[i])
      postForm.value.images.push(res.url)
    }
  } catch (err: any) {
    ElMessage.error(err?.message || '图片上传失败')
  } finally {
    uploading.value = false
    uploadProgress.value = ''
  }
}

function removeImage(index: number) {
  postForm.value.images.splice(index, 1)
}

/** 按钮式前后移动：拖动之外的保底操作，触屏/不熟悉拖拽也能调顺序 */
function moveImage(index: number, delta: number) {
  const target = index + delta
  if (target < 0 || target >= postForm.value.images.length) return
  const list = [...postForm.value.images]
  ;[list[index], list[target]] = [list[target], list[index]]
  postForm.value.images = list
}

function onImageDragStart(index: number, e: DragEvent) {
  dragIndex.value = index
  dropIndex.value = -1
  if (e.dataTransfer) {
    e.dataTransfer.effectAllowed = 'move'
    e.dataTransfer.setData('text/plain', String(index))
  }
}

function onImageDragOver(index: number) {
  if (dragIndex.value === -1) return
  dropIndex.value = index
}

function onImageDragLeave(index: number) {
  if (dropIndex.value === index) dropIndex.value = -1
}

function onImageDrop(index: number) {
  const from = dragIndex.value
  if (from >= 0 && from !== index) {
    const list = [...postForm.value.images]
    const [moved] = list.splice(from, 1)
    list.splice(index, 0, moved)
    postForm.value.images = list
  }
  dragIndex.value = -1
  dropIndex.value = -1
}

function onImageDragEnd() {
  dragIndex.value = -1
  dropIndex.value = -1
}

async function publish() {
  if (!postForm.value.title.trim() || !postForm.value.content.trim()) {
    ElMessage.warning('请填写标题和内容')
    return
  }
  publishing.value = true
  try {
    // 分类跟随圈子：圈子本身就是内容归属，不再单独选类型
    const circle = circles.value.find((c) => c.id === postForm.value.circle_id)
    await createPost({
      category: circle?.category || '分享',
      title: postForm.value.title.trim(),
      content: postForm.value.content.trim(),
      cover_text: postForm.value.cover_text.trim() || null,
      images: postForm.value.images,
      circle_id: postForm.value.circle_id,
    })
    composeOpen.value = false
    ElMessage.success('已发布')
    await fetchPosts()
  } catch (e: any) {
    ElMessage.error(e?.response?.data?.detail || '发布失败')
  } finally { publishing.value = false }
}
async function like(p: CommunityPost) {
  try {
    const r = await toggleLike(p.id)
    p.liked = r.liked
    p.like_count = r.count
  } catch { /* ignore */ }
}

function openCommunityDetail(p: CommunityPost, focusComment = false) {
  detailPostId.value = p.id
  focusCommunityComment.value = focusComment
}

/** 互动消息里点帖子：直接打开社区详情 */
function onInteractionPost(post: CommunityPost) {
  openCommunityDetail(post)
}
/** 详情页里点赞/评论后，把计数同步回瀑布流卡片 */
function onCommunityPostUpdated(updated: CommunityPost) {
  const i = posts.value.findIndex((p) => p.id === updated.id)
  if (i >= 0) posts.value[i] = { ...posts.value[i], ...updated }
}
function onCommunityPostDeleted(id: number) {
  posts.value = posts.value.filter((p) => p.id !== id)
  detailPostId.value = 0
}

/**
 * /student/news 与 /student/community 复用同一个组件实例，路由切换只改
 * communityOnly 这个 prop，不会重新执行 onMounted。若不在这里重置页签，
 * 从交流社区点「校园资讯」后 tab 仍是 community，页面会同时渲染资讯工具栏
 * 和社区瀑布流（看起来像没切换）。
 */
watch(
  () => props.communityOnly,
  (only) => {
    if (only) {
      tab.value = 'community'
      ensureLoaded('community')
      return
    }
    if (tab.value !== 'community') return
    const queryTab = typeof route.query.tab === 'string' ? route.query.tab : ''
    tab.value = tabs.some((t) => t.key === queryTab) ? (queryTab as TabKey) : 'recommend'
    ensureLoaded(tab.value)
    void loadNews()
  },
)

/**
 * 顶栏「投稿 → 发布动态」/「互动」在已经打开本组件时只会改 query，
 * 不会重新挂载（/student/news 与 /student/community 共用一个实例），
 * 因此除 onMounted 外这里也要跟随 query 打开对应弹窗。
 */
watch(
  () => [route.query.compose, route.query.interactions],
  ([compose, interactions]) => {
    if (isMobile.value) return
    if (compose === '1') {
      openCompose()
      const query = { ...route.query }
      delete query.compose
      void router.replace({ path: route.path, query })
    } else if (interactions === '1') {
      interactionsOpen.value = true
      const query = { ...route.query }
      delete query.interactions
      void router.replace({ path: route.path, query })
    }
  },
)

onMounted(async () => {
  if (isMobile.value) {
    const post = typeof route.query.post === 'string' ? route.query.post : ''
    void router.replace(props.communityOnly
      ? { path: '/student/campus', query: { tab: 'community', ...(post ? { post } : {}) } }
      : '/student/campus')
    return
  }
  // 独立社区页：固定社区视图，不再加载资讯
  if (props.communityOnly) {
    tab.value = 'community'
    ensureLoaded('community')
    if (route.query.compose === '1') {
      openCompose()
      void router.replace('/student/community')
    } else if (route.query.interactions === '1') {
      interactionsOpen.value = true
      void router.replace('/student/community')
    }
    return
  }
  const queryTab = typeof route.query.tab === 'string' ? route.query.tab : ''
  // 旧链接 ?tab=community 改道独立社区页；?tab=resources 保留在本页资源视图
  if (queryTab === 'community') {
    void router.replace('/student/community')
    return
  }
  if (tabs.some((t) => t.key === queryTab)) tab.value = queryTab as TabKey
  ensureLoaded(tab.value)
  await loadNews()
})
</script>

<style scoped>
.stu-campus-hub {
  /* 页面自己承担滚动：.main-area 是 overflow:hidden，页面根不设滚动就会整页被裁掉 */
  height: 100%;
  overflow-y: auto;
  overscroll-behavior-y: contain;
  scrollbar-width: thin;
  scrollbar-color: #d5d9e0 transparent;
}
.stu-campus-hub::-webkit-scrollbar { width: 6px; }
.stu-campus-hub::-webkit-scrollbar-thumb { background: #d5d9e0; border-radius: 6px; }
.stu-campus-hub::-webkit-scrollbar-track { background: transparent; }

/* 头条式两栏：左侧信息流 + 右侧热榜，热榜吸顶跟随滚动 */
.news-desk {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: 26px;
  align-items: start;
}
.news-desk.is-wide { display: block; }
.news-main { min-width: 0; }

.campus-head { align-items: center; margin-bottom: 16px; }
.campus-head h1 { font-size: 30px; }
/* 页头已删除，刷新 / 发帖收进工具栏右侧 */
.hub-toolbar-actions { display: flex; align-items: center; gap: 8px; flex-shrink: 0; }

/* ===== 头条式资讯版式：去掉卡片外框，分类回归文字页签 + 红色选中态 ===== */
.stu-campus-hub:not(.is-community-only) .hub-surface {
  background: transparent;
  border: 0;
  border-radius: 0;
  box-shadow: none;
  overflow: visible;
}
.stu-campus-hub:not(.is-community-only) .hub-toolbar {
  /* 滚动到顶后分类/搜索/刷新整行吸顶；top:-24 是为了抵消 .stu-page 的顶部内边距，
     让吸顶条贴住内容区上沿，否则上方会露出 24px 正在滚动的列表文字。
     背景必须不透明，否则轮播和列表会透出来。 */
  position: sticky;
  top: -24px;
  z-index: 30;
  padding: 0;
  border-bottom: 1px solid var(--stu-border, #e9ebee);
  background: var(--stu-bg, #fff);
}
.stu-campus-hub .hub-tabs {
  gap: 28px;
  padding: 0;
  border-radius: 0;
  background: transparent;
}
.stu-campus-hub .hub-tab {
  padding: 16px 0 14px;
  border-radius: 0;
  color: var(--stu-muted, #6b7280);
  font-size: 15px;
  font-weight: 600;
  transition: color .2s ease;
}
.stu-campus-hub .hub-tab::after { display: none; }
.stu-campus-hub .hub-tab:hover { background: transparent; color: #ed4040; }
.stu-campus-hub .hub-tab.is-active {
  background: transparent;
  color: #ed4040;
  font-weight: 700;
  box-shadow: none;
}
.stu-campus-hub .hub-tab.is-active:hover { background: transparent; color: #ed4040; }

/* 搜索框：头条没有的入口保留功能，但收成无底色的细描边，不抢分类的视觉 */
.stu-campus-hub .hub-toolbar .hub-search {
  flex-basis: 230px;
  height: 34px;
  padding: 0 12px;
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: 6px;
  background: transparent;
}
.stu-campus-hub .hub-toolbar .hub-search:focus-within {
  border-color: #f0a6a6;
  background: transparent;
}
.stu-campus-hub .hub-toolbar .hub-search input { font-size: 12.5px; }
/* 工具栏的「刷新」收成文字按钮，别在头条式页签旁突出一颗胶囊 */
.stu-campus-hub:not(.is-community-only) .hub-toolbar .hub-toolbar-actions :deep(.stu-btn) {
  padding: 0 4px;
  border-color: transparent;
  background: transparent;
  color: var(--stu-subtle, #9aa0a6);
}
.stu-campus-hub:not(.is-community-only) .hub-toolbar .hub-toolbar-actions :deep(.stu-btn:hover) {
  background: transparent;
  color: #ed4040;
}

.hub-search {
  position: relative;
  display: flex;
  align-items: center;
  gap: 8px;
  flex: 0 0 300px;
  height: 40px;
  padding: 0 14px;
  border: 1px solid transparent;
  border-radius: var(--stu-radius-pill, 999px);
  background: #f3f4f6;
  color: var(--stu-subtle, #9aa0a6);
  transition: background .2s ease, border-color .2s ease;
}
.hub-search:focus-within { border-color: var(--stu-ink, #111318); background: #fff; }
.hub-search input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--stu-ink, #111318);
  font-family: inherit;
  font-size: 13.5px;
}
.hub-search input::placeholder { color: var(--stu-subtle, #9aa0a6); }
.hub-search input::-webkit-search-cancel-button { display: none; }
.hub-search-clear {
  border: 0;
  background: none;
  padding: 0 2px;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
}
.hub-search-clear:hover { color: var(--stu-ink, #111318); }

/* 分类 / 圈子 / 搜索 / 刷新发帖整行吸顶：页面根是滚动容器，吸顶时不随卡片滚走 */
.community-subbar {
  position: sticky;
  top: 0;
  z-index: 30;
  gap: 6px;
  /* 整行不换行：分类区可横向滚动，右侧工具/搜索/按钮按剩余空间弹性伸缩 */
  flex-wrap: nowrap;
  overflow-x: auto;
  scrollbar-width: none;
}
.community-subbar::-webkit-scrollbar { display: none; }
.community-cats {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: nowrap;
  flex: 0 1 auto;
  /* 限制分类区宽度：一次只展示 6 个完整胶囊，其余在区内横向滚动 */
  max-width: 350px;
  min-width: 0;
  overflow-x: auto;
  overflow-y: hidden;
  scrollbar-width: none;
  cursor: grab;
}
.community-cats:active { cursor: grabbing; }
.community-cats::-webkit-scrollbar { display: none; }
.community-cats .hub-chip {
  flex: 0 0 auto;
  height: 26px;
  padding: 0 7px;
  font-size: 11px;
  white-space: nowrap;
}
/* 分类右侧的一整组：圈子 + 搜索 + 刷新/发帖 */
.community-right {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-left: auto;
  flex-wrap: nowrap;
  /* 按内容宽度紧凑排布，整组由 margin-left:auto 推到最右；空间不足时再收缩 */
  flex: 0 1 auto;
  min-width: 0;
}
.community-tools { display: flex; align-items: center; gap: 6px; flex-wrap: nowrap; flex-shrink: 0; }
.community-subbar .hub-toolbar-actions { gap: 6px; flex-shrink: 0; }
/* 社区顶栏操作按钮比全局 sm 再缩一档 */
.community-subbar .stu-btn.is-sm { height: 26px; padding: 0 10px; font-size: 11.5px; }

/* 宽度收窄时逐级压缩：先缩间距/内边距/字号，再收窄搜索框，最窄时隐藏次要文字只留图标 */
@media (max-width: 1180px) {
  .community-cats { gap: 8px; }
  .community-cats .hub-chip { height: 26px; padding: 0 7px; font-size: 11px; }
  .community-tools { gap: 6px; }
  .community-subbar .community-search { flex: 1 1 auto; min-width: 100px; }
}
@media (max-width: 920px) {
  .community-cats { gap: 8px; }
  .community-cats .hub-chip { height: 26px; padding: 0 7px; font-size: 11px; }
  .community-interact-btn span,
  .manage-link { display: none; }
  .community-subbar .community-search { flex: 1 1 auto; min-width: 90px; }
}
.community-interact-btn {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 26px;
  padding: 0 8px;
  border: 1px solid #e5e7eb;
  border-radius: 999px;
  background: #fff;
  color: #4b5563;
  font-family: inherit;
  font-size: 11.5px;
  font-weight: 550;
  cursor: pointer;
  transition: background .16s ease, border-color .16s ease;
}
.community-interact-btn:hover { background: #f7f7f8; border-color: #d8dce2; }
.community-interact-badge {
  position: absolute;
  top: -5px;
  right: -5px;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: 999px;
  background: #fa5151;
  color: #fff;
  font-size: 10px;
  font-style: normal;
  font-weight: 600;
  line-height: 16px;
  text-align: center;
}
.community-search { flex: 1 1 auto; min-width: 100px; max-width: 180px; height: 26px; }
.community-search input { font-size: 12px; }
.circle-switch-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 7px;
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: var(--stu-radius-pill, 999px);
  background: #fff;
  color: var(--stu-ink-2, #374151);
  font-family: inherit;
  font-size: 11px;
  cursor: pointer;
  transition: border-color .18s ease, color .18s ease;
}
.circle-switch-btn:hover { border-color: #cbd5ff; color: var(--stu-primary, #4d6bfe); }
.manage-link {
  border: 0;
  background: none;
  padding: 0;
  color: var(--stu-muted, #6b7280);
  font-family: inherit;
  font-size: 11px;
  cursor: pointer;
}
.manage-link:hover { color: var(--stu-primary, #4d6bfe); }

/* ===== 焦点轮播白卡：多重点稿自动切换，高度比 240 缩一档 ===== */
.campus-feature {
  margin-bottom: 4px;
  background: transparent;
}
.feature-carousel {
  min-width: 0;
  --feature-height: 200px;
}
.feature-carousel :deep(.el-carousel__container) {
  border-radius: 16px;
}
.feature-carousel .feature-lead {
  width: 100%;
  height: 100%;
  min-height: 0;
}
.feature-carousel :deep(.el-carousel__arrow) {
  width: 30px;
  height: 30px;
  background: rgba(255, 255, 255, .94);
  color: var(--stu-ink, #111318);
  box-shadow: 0 4px 14px rgba(17, 19, 24, .16);
}
.feature-carousel :deep(.el-carousel__arrow:hover) {
  background: #fff;
  color: var(--stu-primary, #4d6bfe);
}
.feature-lead {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(190px, .8fr);
  min-height: 200px;
  padding: 0;
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: 16px;
  overflow: hidden;
  background: var(--stu-surface, #fff);
  color: var(--stu-ink, #111318);
  text-align: left;
  font-family: inherit;
  cursor: pointer;
  box-shadow: 0 6px 20px rgba(17, 19, 24, .05);
  transition: border-color .24s ease, box-shadow .24s ease;
}
.feature-lead:hover {
  border-color: #dde1e8;
  box-shadow: 0 12px 30px rgba(17, 19, 24, .08);
}
.feature-copy {
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 5px;
  min-width: 0;
  padding: 16px 22px;
}
.feature-kicker {
  display: inline-flex;
  align-self: flex-start;
  padding: 2px 9px;
  border-radius: 999px;
  background: var(--stu-primary-weak, #eef2ff);
  color: var(--stu-primary, #4d6bfe);
  font-size: 10.5px;
  font-weight: 650;
}
.feature-title {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  color: var(--stu-ink, #111318);
  font-size: 19.5px;
  line-height: 1.45;
  font-weight: 720;
  letter-spacing: -0.02em;
  transition: color .18s ease;
}
.feature-lead:hover .feature-title { color: #ed4040; }
.feature-desc {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  max-width: 600px;
  color: var(--stu-muted, #6b7280);
  font-size: 12.5px;
  line-height: 1.55;
}
.feature-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-top: 3px;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 11.5px;
}
.feature-meta em { font-style: normal; }
.feature-meta i {
  color: var(--stu-ink, #111318);
  font-style: normal;
  font-weight: 650;
  transition: transform .2s ease;
}
.feature-lead:hover .feature-meta i { transform: translateX(3px); }

.feature-visual {
  position: relative;
  display: grid;
  place-items: center;
  min-height: 100%;
  overflow: hidden;
  background: #f2f4f8;
}
.feature-visual.is-mark::after {
  content: '';
  position: absolute;
  inset: 0;
  background: radial-gradient(circle at 30% 18%, rgba(255, 255, 255, .7), transparent 58%);
  pointer-events: none;
}
.feature-visual-mark {
  font-size: 64px;
  font-weight: 800;
  line-height: 1;
  letter-spacing: -4px;
  user-select: none;
}
.feature-visual.has-image .feature-visual-mark {
  color: #c2c8d2;
  font-size: 42px;
  letter-spacing: 0;
}
.feature-visual img {
  position: absolute;
  inset: 12px;
  z-index: 1;
  width: calc(100% - 24px);
  height: calc(100% - 24px);
  object-fit: contain;
  display: block;
  transition: transform .5s var(--stu-ease, ease);
}
.feature-lead:hover .feature-visual img { transform: scale(1.03); }
.feature-tone-0 { background: linear-gradient(145deg, #eef2ff, #dfe6ff); color: #4d6bfe; }
.feature-tone-1 { background: linear-gradient(145deg, #eef4ff, #dbe6fb); color: #3d56d6; }
.feature-tone-2 { background: linear-gradient(145deg, #ecfdf3, #d9f7e4); color: #16a34a; }
.feature-tone-3 { background: linear-gradient(145deg, #fffaeb, #ffefc7); color: #d97706; }
.feature-tone-4 { background: linear-gradient(145deg, #fdf2f8, #fbe0ee); color: #db2777; }

/* ===== 右侧热榜：吸顶，数字榜单 + 置顶箭头 + 热/新标签 ===== */
.rank-rail {
  position: sticky;
  top: 0;
  align-self: start;
  min-width: 0;
  padding: 2px 0 10px;
  background: var(--stu-surface, #fff);
}
.rank-head {
  display: flex;
  align-items: center;
  gap: 7px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--stu-border, #e9ebee);
}
.rank-flame { display: inline-flex; color: #f04142; }
.rank-head b { color: var(--stu-ink, #111318); font-size: 17px; font-weight: 700; letter-spacing: -0.01em; }
.rank-shuffle {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-left: auto;
  padding: 2px 0;
  border: 0;
  background: none;
  color: var(--stu-subtle, #9aa0a6);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
  transition: color .18s ease;
}
.rank-shuffle:hover { color: #ed4040; }

.rank-list { margin: 2px 0 0; padding: 0; list-style: none; }
.rank-row {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  width: 100%;
  padding: 10px 0;
  border: 0;
  background: none;
  text-align: left;
  font-family: inherit;
  cursor: pointer;
}
.rank-row:hover .rank-title { color: #ed4040; }
.rank-no {
  flex: 0 0 17px;
  width: 17px;
  color: #b6bbc4;
  font-size: 13.5px;
  font-weight: 600;
  line-height: 1.5;
  text-align: center;
  font-variant-numeric: tabular-nums;
}
.rank-no.is-top {
  color: #f04142;
  font-size: 16px;
  font-weight: 700;
  line-height: 1.3;
}
.rank-title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  color: var(--stu-ink-2, #374151);
  font-size: 14px;
  line-height: 1.5;
  text-overflow: ellipsis;
  white-space: nowrap;
  transition: color .18s ease;
}
.rank-tag {
  flex: 0 0 auto;
  margin-top: 2px;
  padding: 0 4px;
  border-radius: 2px;
  font-size: 10px;
  font-style: normal;
  font-weight: 600;
  line-height: 16px;
}
.rank-tag.is-hot { background: rgba(240, 65, 66, .1); color: #e53536; }
.rank-tag.is-new { background: rgba(224, 123, 0, .12); color: #d97706; }
.rank-empty { margin: 16px 0; color: var(--stu-subtle, #9aa0a6); font-size: 12.5px; }
.rank-note {
  margin: 12px 0 0;
  padding-top: 12px;
  border-top: 1px solid var(--stu-border, #e9ebee);
  color: var(--stu-subtle, #9aa0a6);
  font-size: 11.5px;
  line-height: 1.6;
}

.feed-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 20px 0 8px;
  border-bottom: 0;
}
.feed-heading b {
  position: relative;
  padding-left: 11px;
  color: var(--stu-ink, #111318);
  font-size: 19px;
  font-weight: 700;
  letter-spacing: -0.01em;
}
.feed-heading b::before {
  content: '';
  position: absolute;
  left: 0;
  top: 3px;
  bottom: 3px;
  width: 3px;
  border-radius: 2px;
  background: #ed4040;
}
.feed-heading span { color: var(--stu-subtle, #9aa0a6); font-size: 12px; }
.feed-heading-right { display: flex; align-items: center; gap: 14px; }
.feed-heading-date { color: var(--stu-muted, #6b7280); font-size: 12px; }

/* 分页移到列表底部居中，顶部标题只留栏目名与当日日期 */
.feed-pager {
  display: flex;
  justify-content: center;
  padding: 24px 0 6px;
}
.feed-pager :deep(.el-pagination) { --el-pagination-font-size: 13px; }
.stu-campus-hub .feed-pager :deep(.el-pager li),
.stu-campus-hub .feed-pager :deep(button) {
  background: transparent !important;
  color: var(--stu-muted, #6b7280) !important;
}
.stu-campus-hub .feed-pager :deep(.el-pager li.is-active) {
  background: transparent !important;
  color: #ed4040 !important;
  font-weight: 700;
}
.stu-campus-hub .feed-pager :deep(.el-pager li:hover),
.stu-campus-hub .feed-pager :deep(button:hover:not(:disabled)) {
  background: transparent !important;
  color: #ed4040 !important;
}

.hub-pin {
  padding: 1px 6px;
  border-radius: 2px;
  background: rgba(240, 65, 66, .1);
  color: #e53536;
  font-size: 10px;
  font-weight: 600;
}
.hub-feed { display: flex; flex-direction: column; }
.hub-row {
  display: flex;
  align-items: flex-start;
  gap: 26px;
  padding: 13px 0;
  border-bottom: 1px solid var(--stu-border, #e9ebee);
}
.hub-row:last-child { border-bottom: 0; }
.hub-row.is-clickable { cursor: pointer; }
.hub-row:hover .hub-row-title { color: #ed4040; }
.hub-row-body { flex: 1; min-width: 0; }
.hub-row-title {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  margin: 0;
  color: var(--stu-ink, #111318);
  font-size: 17px;
  line-height: 1.5;
  font-weight: 400;
  letter-spacing: 0;
  transition: color .18s ease;
}
.hub-row-desc {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  max-width: 760px;
  margin: 6px 0 0;
  color: var(--stu-muted, #6b7280);
  font-size: 13px;
  line-height: 1.65;
}
.hub-row-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 6px;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 12px;
}
.hub-row-meta { display: flex; align-items: center; gap: 6px; min-width: 0; flex-wrap: wrap; }
.hub-cat { color: var(--stu-muted, #6b7280); font-weight: 400; }
.hub-dot { color: #d1d5db; }
.hub-source { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.hub-row-actions { display: flex; align-items: center; gap: 14px; flex-shrink: 0; }
.hub-row-actions button {
  border: 0;
  background: none;
  padding: 2px 0;
  color: var(--stu-subtle, #9aa0a6);
  font-family: inherit;
  font-size: 12px;
  font-weight: 400;
  cursor: pointer;
  transition: color .18s ease;
}
.hub-row-actions button:hover { color: var(--stu-ink, #111318); }
.hub-row-actions button.is-on { color: #ed4040; }
.hub-row-actions button.is-primary { color: var(--stu-subtle, #9aa0a6); font-weight: 400; }
.hub-row:hover .hub-row-actions button.is-primary { color: #ed4040; }

/* 配图放在标题右侧，和头条信息流一致 */
.hub-thumb {
  position: relative;
  flex: 0 0 180px;
  width: 180px;
  height: 100px;
  border-radius: 4px;
  overflow: hidden;
  display: grid;
  place-items: center;
  font-size: 22px;
  font-weight: 720;
  letter-spacing: 2px;
  user-select: none;
}
.hub-thumb-mark {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  opacity: .75;
}
.hub-thumb img {
  position: relative;
  z-index: 1;
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}
.tone-0 { background: #eef2ff; color: #4d6bfe; }
.tone-1 { background: #f2f3f5; color: #374151; }
.tone-2 { background: #ecfdf3; color: #16a34a; }
.tone-3 { background: #fffaeb; color: #d97706; }
.tone-4 { background: #fdf2f8; color: #db2777; }

/* ===== 独立社区页：去掉外层白卡，瀑布流直接铺在页面上 ===== */
.stu-campus-hub.is-community-only .hub-surface {
  /* 上移 8px 用 margin 而不是滚动容器的 padding-top：Chrome 的 sticky 在带
     padding-top 的滚动容器里会贴着 padding 下沿停（实测 top:0 仍留一条 8px
     空隙，卡片会从缝里露出来），换成子元素外边距后吸顶才能严丝合缝。 */
  margin-top: 8px;
  background: transparent;
  border: 0;
  border-radius: 0;
  box-shadow: none;
  overflow: visible;
}
.stu-campus-hub.is-community-only .hub-toolbar { border-bottom-color: transparent; }
.stu-campus-hub.is-community-only .feed-heading {
  border-bottom: 0;
  padding: 12px 2px;
}
.stu-campus-hub.is-community-only .feed-heading b {
  padding-left: 0;
  font-size: 13px;
  font-weight: 700;
}
.stu-campus-hub.is-community-only .feed-heading span { font-size: 10.5px; }
.stu-campus-hub.is-community-only .feed-heading b::before { display: none; }

/* 小红书式瀑布流：图片 / 文字封面 + 标题 + 作者 / 点赞 / 评论 */
.community-waterfall {
  display: flex;
  align-items: flex-start;
  gap: 32px;
  padding: 2px 0 16px;
}
.wf-col {
  flex: 1 1 0;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 32px;
}
.wf-card {
  margin: 0;
  background: #fff;
  border: 1px solid #ececf0;
  border-radius: 16px;
  overflow: hidden;
  cursor: pointer;
  box-shadow: 0 1px 2px rgba(17, 19, 24, .04);
  transition: transform .2s ease, box-shadow .2s ease;
}
.wf-card:hover { transform: translateY(-2px); box-shadow: 0 12px 28px rgba(17, 19, 24, .08); }
.wf-cover {
  position: relative;
  aspect-ratio: 4 / 5;
  display: grid;
  place-items: center;
  padding: 18px;
  overflow: hidden;
}
.wf-cover.has-image { padding: 0; background: #f2f4f8; }
.wf-cover img { width: 100%; height: 100%; object-fit: cover; display: block; }
.wf-cover-text {
  margin: 0;
  color: #fff;
  font-size: 15px;
  line-height: 1.65;
  font-weight: 600;
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
  word-break: break-word;
}
.wf-cat {
  position: absolute;
  top: 10px;
  left: 10px;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(17, 19, 24, .42);
  color: #fff;
  font-size: 10.5px;
  font-weight: 600;
  backdrop-filter: blur(4px);
}
.wf-cover.tone-0 { background: linear-gradient(145deg, #5b7cff, #7c5cff); }
.wf-cover.tone-1 { background: linear-gradient(145deg, #64748b, #334155); }
.wf-cover.tone-2 { background: linear-gradient(145deg, #34c77b, #15803d); }
.wf-cover.tone-3 { background: linear-gradient(145deg, #f6b73c, #d97706); }
.wf-cover.tone-4 { background: linear-gradient(145deg, #f472b6, #db2777); }
.wf-body { padding: 14px; }
.wf-title {
  margin: 0;
  color: var(--stu-ink, #111318);
  font-size: 15px;
  line-height: 1.45;
  font-weight: 650;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.wf-summary {
  margin: 6px 0 0;
  color: var(--stu-muted, #6b7280);
  font-size: 12.5px;
  line-height: 1.55;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.wf-foot { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-top: 11px; }
.wf-author { display: inline-flex; align-items: center; gap: 6px; min-width: 0; color: var(--stu-muted, #6b7280); }
.wf-author b { font-size: 12px; font-weight: 550; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.wf-mascot-avatar {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  object-fit: contain;
  filter: grayscale(1);
  flex-shrink: 0;
  background: var(--stu-bg, #f5f6f8);
}
.wf-stats { display: inline-flex; align-items: center; gap: 10px; flex-shrink: 0; color: var(--stu-subtle, #9aa0a6); font-size: 12px; }
.wf-like {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 0;
  border: 0;
  background: none;
  color: inherit;
  font: inherit;
  cursor: pointer;
}
.wf-like:hover { color: #ff2442; }
.wf-like.is-on { color: #ff2442; font-weight: 650; }
.wf-comment {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 0;
  border: 0;
  background: none;
  color: inherit;
  font: inherit;
  cursor: pointer;
}
.wf-comment:hover { color: var(--stu-primary, #4d6bfe); }

/* 瀑布流分批加载 */
.community-more { display: flex; justify-content: center; padding: 6px 0 24px; }
.community-more button {
  height: 34px;
  padding: 0 18px;
  border: 1px solid #e5e7eb;
  border-radius: 999px;
  background: #fff;
  color: var(--stu-muted, #6b7280);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
  transition: border-color .18s ease, color .18s ease, background .18s ease;
}
.community-more button:hover { border-color: #cbd5ff; color: var(--stu-primary, #4d6bfe); background: #f7f9ff; }

/* 社区页：分类行去掉底色与外框，整体上移；吸顶时必须是不透明底色，否则卡片会透出来。
   注意滚动容器本身不能留 padding-top（见 .is-community-only .hub-surface 的说明），
   否则吸顶后上方会露出 8px 的卡片。 */
.stu-campus-hub.is-community-only { padding-top: 0; }
.stu-campus-hub.is-community-only .community-subbar {
  background: var(--stu-bg, #fff);
  border-bottom: 0;
  /* 吸顶条上下留白再加高一档 */
  padding-top: 16px;
  padding-bottom: 20px;
}
.stu-campus-hub.is-community-only .community-subbar.is-stuck {
  box-shadow: 0 10px 24px -18px rgba(17, 19, 24, .55);
}

/* ===== 小红书式发布弹窗 ===== */
.xh-compose {
  display: grid;
  /* 左栏收窄、右栏留足书写宽度，避免左边一个大空块、右边挤成一条 */
  grid-template-columns: 340px minmax(0, 1fr);
  grid-template-rows: auto 1fr;
}
.xh-head {
  grid-column: 1 / -1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 14px 20px;
  border-bottom: 1px solid #f0f0f0;
  background: #fff;
}
.xh-head-main { display: flex; align-items: center; gap: 10px; min-width: 0; }
.xh-head-icon {
  width: 38px; height: 38px;
  flex-shrink: 0;
  display: grid; place-items: center;
  border-radius: 12px;
  background: linear-gradient(135deg, #ff6b83, #ff2442);
  color: #fff;
  box-shadow: 0 8px 18px rgba(255, 36, 66, .22);
}
.xh-head-text { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.xh-title { font-size: 16px; font-weight: 700; color: #1d2129; line-height: 1.2; }
.xh-subtitle {
  font-size: 11.5px;
  color: #9aa0a6;
  line-height: 1.3;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.xh-close {
  width: 30px; height: 30px;
  flex-shrink: 0;
  border: 0; border-radius: 50%;
  background: #f5f6f8; color: #86909c;
  font-size: 20px; line-height: 1; cursor: pointer;
  transition: background .15s ease, color .15s ease;
}
.xh-close:hover { background: #eef0f3; color: #1d2129; }
.xh-media {
  display: flex;
  flex-direction: column;
  min-height: 460px;
  padding: 22px;
  border-right: 1px solid #eef0f3;
  background: #f4f6f9;
}
/* 无论空态还是已有图，都把上传区/缩略图组垂直居中，避免图片少时下方一大片空灰 */
.xh-media { justify-content: center; }
.xh-img-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 10px; }
.xh-img-grid.is-empty { grid-template-columns: 1fr; }
.xh-img {
  position: relative; aspect-ratio: 1; border-radius: 12px; overflow: hidden;
  background: #fff; cursor: grab;
  transition: opacity .15s ease, outline-color .15s ease;
}
.xh-img:active { cursor: grabbing; }
.xh-img.is-dragging { opacity: .4; }
.xh-img.is-drop { outline: 2px solid #ff2442; outline-offset: 2px; }
.xh-img img { width: 100%; height: 100%; object-fit: cover; display: block; pointer-events: none; }
.xh-img-cover {
  position: absolute; top: 6px; left: 6px;
  padding: 2px 7px;
  border-radius: 6px;
  background: rgba(17, 19, 24, .55);
  color: #fff;
  font-size: 10px; line-height: 1.4;
  backdrop-filter: blur(4px);
}
.xh-img-move {
  position: absolute; left: 6px; bottom: 6px;
  display: flex; gap: 4px;
  opacity: .82;
  transition: opacity .15s ease;
}
.xh-img:hover .xh-img-move { opacity: 1; }
.xh-img-move button {
  width: 24px; height: 24px;
  display: grid; place-items: center;
  border: 0; border-radius: 50%;
  background: rgba(17, 19, 24, .55);
  color: #fff;
  font-size: 15px; line-height: 1;
  cursor: pointer;
}
.xh-img-move button:disabled { opacity: .3; cursor: default; }
.xh-img-del {
  position: absolute; top: 6px; right: 6px;
  width: 22px; height: 22px;
  border: 0; border-radius: 50%;
  background: rgba(17, 19, 24, .55); color: #fff;
  font-size: 15px; line-height: 1; cursor: pointer;
}
.xh-upload {
  aspect-ratio: 1;
  display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6px;
  border: 1.5px dashed #c9ced8; border-radius: 12px;
  background: #fff; color: #4e5969;
  font-family: inherit; font-size: 12px; font-weight: 500; cursor: pointer;
  transition: border-color .18s ease, color .18s ease, background .18s ease;
}
.xh-upload:hover { border-color: #ff2442; color: #ff2442; background: #fffafb; }
.xh-upload em { font-style: normal; font-size: 11px; font-weight: 400; color: #9aa0a6; }
.xh-img-grid.is-empty .xh-upload {
  aspect-ratio: auto;
  min-height: 300px;
  gap: 10px;
  border-radius: 16px;
  font-size: 13.5px;
}
/* 空状态：图标放进浅灰圆底，避免一大块纯白没有视觉落点 */
.xh-img-grid.is-empty .xh-upload .el-icon {
  width: 54px; height: 54px;
  display: inline-flex; align-items: center; justify-content: center;
  border-radius: 50%;
  background: #f1f3f6;
  color: #4e5969;
  font-size: 30px !important;
}
.xh-media-tip { margin: 12px 0 0; font-size: 11.5px; color: #86909c; text-align: center; }
.xh-form { display: flex; flex-direction: column; padding: 20px 26px 18px; min-height: 0; }
.xh-input-title {
  width: 100%; border: 0; outline: none; padding: 2px 0;
  font-family: inherit; font-size: 20px; font-weight: 700; color: #1d2129;
}
.xh-input-title::placeholder { color: #a9b0bb; }
.xh-input-content {
  flex: 1; min-height: 180px; margin-top: 8px;
  border: 0; outline: none; resize: none;
  font-family: inherit; font-size: 14.5px; line-height: 1.8; color: #374151;
}
.xh-input-content::placeholder { color: #a9b0bb; }
.xh-field { display: flex; align-items: center; gap: 12px; margin-top: 14px; }
/* 正文和底部设置区之间加一条浅分隔，避免整块纯白没有层次 */
.xh-input-content + .xh-field {
  margin-top: 12px;
  padding-top: 16px;
  border-top: 1px solid #f1f2f5;
}
.xh-label { width: 52px; flex-shrink: 0; font-size: 13px; color: #6b7280; }
.xh-chips { display: flex; flex-wrap: wrap; gap: 8px; }
.xh-chip {
  height: 28px; padding: 0 12px;
  border: 1px solid #e5e7eb; border-radius: 999px;
  background: #fff; color: #6b7280;
  font-family: inherit; font-size: 12px; cursor: pointer;
}
.xh-chip.on { border-color: #ff2442; background: #fff1f3; color: #ff2442; font-weight: 600; }
.xh-actions {
  display: flex; align-items: center; justify-content: flex-end; gap: 16px;
  margin-top: auto; padding-top: 14px;
  border-top: 1px solid #f1f2f5;
}
.xh-count { font-size: 11.5px; color: #c0c4cc; font-variant-numeric: tabular-nums; }
.xh-publish {
  height: 36px; padding: 0 22px;
  border: 0; border-radius: 999px;
  background: #ff2442; color: #fff;
  font-family: inherit; font-size: 13.5px; font-weight: 650; cursor: pointer;
}
.xh-publish:disabled { opacity: .6; cursor: not-allowed; }

.community-feed { display: flex; flex-direction: column; }
.community-post {
  padding: 18px 22px;
  border-bottom: 1px solid #f0f0f0;
  transition: background .18s ease;
}
.community-post:last-child { border-bottom: 0; }
.community-post:hover { background: #fafbfc; }
.community-post.is-flash { background: #f2f5ff; }
.post-head { display: flex; align-items: center; gap: 10px; }
.post-who { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.post-who b { color: var(--stu-ink, #111318); font-size: 13px; font-weight: 650; }
.post-who span { color: var(--stu-subtle, #9aa0a6); font-size: 11px; }
.post-cat {
  flex-shrink: 0;
  padding: 3px 9px;
  border-radius: var(--stu-radius-pill, 999px);
  background: #f5f6f8;
  color: var(--stu-muted, #6b7280);
  font-size: 11px;
  font-weight: 550;
}
.post-title {
  margin: 14px 0 6px;
  color: var(--stu-ink, #111318);
  font-size: 18px;
  line-height: 1.45;
  font-weight: 650;
  letter-spacing: -0.01em;
}
.post-content {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  max-width: 980px;
  margin: 0;
  color: var(--stu-ink-2, #374151);
  font-size: 13.5px;
  line-height: 1.7;
}
.post-gallery { display: flex; gap: 8px; margin-top: 12px; overflow: hidden; }
.post-gallery img {
  width: 168px;
  height: 122px;
  object-fit: cover;
  border-radius: 11px;
  background: #f3f4f6;
}
.post-actions {
  display: flex;
  align-items: center;
  gap: 24px;
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid #f3f4f6;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 12px;
}
.post-actions button,
.post-actions span { display: inline-flex; align-items: center; gap: 5px; }
.post-actions button {
  border: 0;
  background: none;
  padding: 0;
  color: var(--stu-subtle, #9aa0a6);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
  transition: color .18s ease;
}
.post-actions button:hover { color: var(--stu-ink, #111318); }
.post-actions button.is-on { color: var(--stu-primary, #4d6bfe); }

.hub-skeleton { padding: 4px 0; }
.hub-skeleton-row {
  display: flex;
  align-items: flex-start;
  gap: 26px;
  padding: 22px 0;
  border-bottom: 1px solid var(--stu-border, #e9ebee);
}
.hub-skeleton-row:last-child { border-bottom: 0; }
.hub-skeleton-copy { flex: 1; display: flex; flex-direction: column; gap: 9px; padding-top: 3px; }
.sk-line {
  display: block;
  height: 11px;
  border-radius: 6px;
  background: #f0f2f5;
  animation: hubPulse 1.4s ease-in-out infinite;
}
.sk-line.w30 { width: 30%; }
.sk-line.w85 { width: 85%; height: 16px; }
.sk-line.w60 { width: 60%; }
.hub-skeleton-thumb {
  flex: 0 0 180px;
  width: 180px;
  height: 100px;
  border-radius: 4px;
  background: #f0f2f5;
  animation: hubPulse 1.4s ease-in-out infinite;
}
@keyframes hubPulse { 0%, 100% { opacity: 1; } 50% { opacity: .55; } }
.compose-circle { color: var(--stu-ink-2, #374151); font-size: 13px; }

.circle-panel { display: flex; flex-direction: column; gap: 22px; max-height: 52vh; overflow-y: auto; }
.circle-group h4 {
  margin: 0 0 8px;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 11px;
  font-weight: 650;
  letter-spacing: 1px;
}
.circle-choice {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 7px 8px;
  border-radius: 12px;
  transition: background .18s ease;
}
.circle-choice:hover { background: #f7f8fa; }
.circle-choice.is-active { background: var(--stu-primary-weak, #eef2ff); }
.circle-choice-main {
  display: flex;
  flex: 1;
  align-items: center;
  gap: 10px;
  min-width: 0;
  border: 0;
  background: none;
  padding: 2px;
  text-align: left;
  font-family: inherit;
  cursor: pointer;
}
.circle-choice-main.is-static { cursor: default; }
.circle-glyph {
  flex: 0 0 34px;
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border-radius: 10px;
  background: #f1f3f5;
  color: var(--stu-ink-2, #374151);
  font-size: 12px;
  font-weight: 700;
}
.circle-choice.is-active .circle-glyph { background: #fff; color: var(--stu-primary, #4d6bfe); }
.circle-text { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.circle-text b { color: var(--stu-ink, #111318); font-size: 13px; font-weight: 600; }
.circle-text em {
  overflow: hidden;
  color: var(--stu-subtle, #9aa0a6);
  font-size: 11px;
  font-style: normal;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.circle-current { flex-shrink: 0; color: var(--stu-primary, #4d6bfe); font-size: 11px; font-weight: 600; }
.circle-leave,
.circle-join {
  flex-shrink: 0;
  border: 0;
  background: none;
  padding: 4px 6px;
  color: var(--stu-subtle, #9aa0a6);
  font-family: inherit;
  font-size: 11.5px;
  cursor: pointer;
}
.circle-leave:hover { color: var(--stu-danger, #dc2626); }
.circle-join {
  padding: 5px 12px;
  border: 1px solid var(--stu-border, #e9ebee);
  border-radius: var(--stu-radius-pill, 999px);
  color: var(--stu-primary, #4d6bfe);
  font-weight: 550;
}
.circle-join:hover { border-color: #cbd5ff; background: var(--stu-primary-weak, #eef2ff); }
.circle-quiet { margin: 8px 0 0; color: var(--stu-subtle, #9aa0a6); font-size: 12px; }

/* 窄窗口：缩短右栏和配图，保证标题仍有可读宽度 */
@media (max-width: 1180px) {
  .news-desk { grid-template-columns: minmax(0, 1fr) 280px; gap: 20px; }
  .hub-row { gap: 20px; }
  .hub-row-title { font-size: 16px; }
  .hub-thumb,
  .hub-skeleton-thumb { flex-basis: 150px; width: 150px; height: 84px; }
  .rank-title { font-size: 13.5px; }
  /* 页签与搜索一起收窄，否则 1024 下第三个页签会被裁掉 */
  .stu-campus-hub .hub-toolbar { gap: 14px; }
  .stu-campus-hub .hub-tabs { gap: 16px; }
  .stu-campus-hub .hub-tab { font-size: 13.5px; }
  .stu-campus-hub .hub-toolbar .hub-search { flex-basis: 170px; }
}

/* 深色模式：文字页签不能退回浅色胶囊，搜索框保持通底 */
:global(html.dark .stu-campus-hub:not(.is-community-only) .hub-tabs),
:global(html.dark .stu-campus-hub:not(.is-community-only) .hub-toolbar .hub-search) {
  background: transparent !important;
}
:global(html.dark .stu-campus-hub:not(.is-community-only) .hub-tab) {
  background: transparent !important;
  color: var(--stu-muted) !important;
}
:global(html.dark .stu-campus-hub:not(.is-community-only) .hub-tab.is-active) {
  background: transparent !important;
  color: #ff7a7a !important;
}
/* 轮播配图区在深色下不要留一块浅灰 */
:global(html.dark .stu-campus-hub .feature-visual) {
  background: #22262e;
}
:global(html.dark .stu-campus-hub .feature-visual.is-mark::after) {
  background: radial-gradient(circle at 30% 18%, rgba(255, 255, 255, .07), transparent 58%);
}

@media (max-width: 767px) {
  .stu-campus-hub { padding-top: 18px; }
  .hub-row { gap: 12px; padding: 15px 16px; }
  .hub-thumb { flex-basis: 96px; width: 96px; height: 62px; border-radius: 9px; font-size: 19px; }
  .hub-skeleton-thumb { flex-basis: 96px; width: 96px; height: 62px; }
  .hub-skeleton-row { padding: 15px 16px; }
  .community-post { padding: 16px; }
  .post-gallery img { width: 130px; height: 96px; }
}
@media (prefers-reduced-motion: reduce) {
  .hub-row, .hub-row-title, .community-post, .post-actions button { transition: none; }
  .sk-line, .hub-skeleton-thumb { animation: none; }
}
</style>

<style>
/* 圈子切换下拉定高，圈子多了在菜单内滚动（菜单 teleport 到 body，需放在非 scoped 样式里） */
.el-popper.circle-switch-menu {
  border-radius: 16px;
  overflow: hidden;
}
.circle-switch-menu .el-dropdown-menu {
  /* 7 个条目完整显示，其余在菜单内滚动；高度停在条目分界线，不会切半个选项 */
  max-height: 214px;
  font-size: 13px;
  border-radius: 16px;
  overflow-y: auto;
  scrollbar-width: thin;
  scrollbar-color: #d5d9e0 transparent;
}
/* 条目比 Element 默认再小一档：13px 字、28px 行高 */
.circle-switch-menu .el-dropdown-menu__item {
  padding: 4px 14px;
  font-size: 13px;
  line-height: 20px;
}
.circle-switch-menu .el-dropdown-menu::-webkit-scrollbar { width: 6px; }
.circle-switch-menu .el-dropdown-menu::-webkit-scrollbar-thumb { background: #d5d9e0; border-radius: 6px; }
.circle-switch-menu .el-dropdown-menu::-webkit-scrollbar-track { background: transparent; }

.stu-hub-dialog { border-radius: 18px; }
.stu-hub-dialog .el-dialog__title { font-weight: 700; color: #111318; }
.stu-hub-dialog .el-button--primary {
  background: #111318 !important;
  border-color: #111318 !important;
  color: #fff !important;
}
.stu-hub-dialog .el-button--primary:hover,
.stu-hub-dialog .el-button--primary:focus {
  background: #262a33 !important;
  border-color: #262a33 !important;
}
/* 小红书式发布弹窗：去掉默认头/内边距，由内部栅格接管 */
.xh-compose-dialog {
  /* 全局 .el-dialog 默认 66vh 上限，会把两栏发布框底部裁掉；这里放宽到视口内 */
  max-height: calc(100vh - 48px) !important;
  max-height: calc(100dvh - 48px) !important;
  border-radius: 20px;
  overflow: hidden;
}
.xh-compose-dialog .el-dialog__header { display: none; }
.xh-compose-dialog .el-dialog__body {
  padding: 0;
  flex: 1;
  min-height: 0;
  overflow-y: auto;
}
/* 学习资源详情 */
.res-detail-cat {
  display: inline-block;
  padding: 2px 8px;
  border-radius: 6px;
  background: #eef2ff;
  color: #4d6bfe;
  font-size: 11px;
  font-weight: 650;
}
.res-detail-title { margin: 10px 0 8px; color: #111318; font-size: 17px; font-weight: 700; line-height: 1.4; }
.res-detail-body { margin: 0; color: #6b7280; font-size: 13px; line-height: 1.7; white-space: pre-wrap; }
/* 外部学习平台 */
.platform-strip { margin: 12px 0 16px; padding: 14px 16px; background: #fff; border-radius: 16px; box-shadow: 0 1px 2px rgba(17, 19, 24, .04); }
.platform-strip-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.platform-strip-head b { display: block; font-size: 14px; color: #111318; }
.platform-strip-head span { display: block; margin-top: 3px; font-size: 11px; color: #9ca3af; }
.platform-record-btn { border: 0; border-radius: 9px; background: #111318; color: #fff; font-size: 12px; padding: 8px 12px; cursor: pointer; flex: none; }
.platform-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; }
.platform-card { display: flex; align-items: center; gap: 8px; padding: 10px; border: 1px solid #eef0f2; border-radius: 12px; background: #fafbfc; cursor: pointer; text-align: left; }
.platform-card:hover { border-color: #d8dce1; background: #fff; }
.platform-logo { width: 30px; height: 30px; border-radius: 9px; background: #eef2ff; color: #4d6bfe; display: flex; align-items: center; justify-content: center; font-size: 13px; font-weight: 700; flex: none; }
.platform-info { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.platform-info b { font-size: 12px; color: #111318; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.platform-info small { font-size: 10px; color: #9ca3af; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.platform-card em { font-style: normal; font-size: 9.5px; color: #4d6bfe; flex: none; }
.record-unit { margin-left: 6px; font-size: 11px; color: #9ca3af; }
.record-hint { margin: 4px 0 0; font-size: 11px; line-height: 1.5; color: #9ca3af; }
@media (max-width: 1100px) {
  .platform-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 767px) {
  .platform-grid { grid-template-columns: 1fr; }
}
</style>