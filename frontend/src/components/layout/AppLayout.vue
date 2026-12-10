<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '../../stores/auth'
import { activeNavTo, chatNavTarget, type NavItem } from '../../utils/navigation'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()

const navItems: NavItem[] = [
  {
    label: '笔记', to: '/notes',
    icon: 'M5 3h10l4 4v14H5zM15 3v4h4M8 12h8M8 16h5',
  },
  {
    label: '文件', to: '/documents',
    icon: 'M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z',
  },
  {
    label: '知识库', to: '/knowledge-bases',
    icon: 'M4 5a2 2 0 0 1 2-2h13v18H6a2 2 0 0 1-2-2zM4 17h15M9 7h5',
  },
  {
    label: '问答', to: '/chats',
    icon: 'M4 5h16v11H8l-4 4zM8 9h8M8 12h5',
  },
  {
    // 管理员看全站、普通用户只看自己，数据范围由后端控制
    label: '用量统计', to: '/dashboard',
    icon: 'M3 13h6V4H3zM11 20h4V9h-4zM17 20h4V3h-4z',
  },
  {
    label: '消息', to: '/messages',
    icon: 'M21 11.5a8.38 8.38 0 0 1-.9 3.8 8.5 8.5 0 0 1-7.6 4.7 8.38 8.38 0 0 1-3.8-.9L3 21l1.9-5.7a8.38 8.38 0 0 1-.9-3.8 8.5 8.5 0 0 1 4.7-7.6 8.38 8.38 0 0 1 3.8-.9h.5a8.48 8.48 0 0 1 8 8v.5z',
  },
]

// 侧栏高亮按路径显式计算：/chats/11 这类可选参数详情页也要把「问答」标出来
const activeTo = computed(() => activeNavTo(route.path, navItems))

// 问答导航目标跟随当前会话 id：点已所在的「问答」是同地址导航，
// 不会触发一次无谓的会话重载让界面闪一下。
const chatNavTo = computed(() => chatNavTarget(route.path, route.params.id))

const displayName = computed(() => auth.user?.nickname ?? auth.user?.username ?? '未登录')
const initial = computed(() => displayName.value.slice(0, 1).toUpperCase())

const menuOpen = ref(false)
const menuRef = ref<HTMLElement | null>(null)
const userButtonRef = ref<HTMLElement | null>(null)
const menuElRef = ref<HTMLElement | null>(null)
const menuStyle = ref({ left: '0px', bottom: '0px' })

// 菜单挂到 body 后不再受侧栏定位影响，按按钮位置固定在视口上
function openMenu(): void {
  const rect = userButtonRef.value?.getBoundingClientRect()
  if (rect !== undefined) {
    menuStyle.value = {
      left: `${rect.right + 8}px`,
      bottom: `${window.innerHeight - rect.bottom}px`,
    }
  }
  menuOpen.value = true
}

function closeMenu(): void {
  menuOpen.value = false
}

function onDocumentClick(event: MouseEvent): void {
  const target = event.target as Node
  if (menuRef.value?.contains(target) === true || menuElRef.value?.contains(target) === true) return
  menuOpen.value = false
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') menuOpen.value = false
}

async function logout(): Promise<void> {
  closeMenu()
  auth.logout()
  await router.replace({ name: 'login' })
}

onMounted(() => {
  document.addEventListener('click', onDocumentClick)
  document.addEventListener('keydown', onKeydown)
  window.addEventListener('resize', closeMenu)
})
onBeforeUnmount(() => {
  document.removeEventListener('click', onDocumentClick)
  document.removeEventListener('keydown', onKeydown)
  window.removeEventListener('resize', closeMenu)
})
</script>

<template>
  <div class="shell">
    <!-- 左侧全高图标条：贴屏幕左边缘竖排，只显示图标，hover 时向右弹出文字 -->
    <aside class="sidebar" aria-label="主导航">
      <RouterLink class="brand" to="/">
        <span class="brand__mark" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M4 5a2 2 0 0 1 2-2h8l6 6v10a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2z" />
            <path d="M14 3v6h6" />
            <path d="M8 13h8M8 17h5" />
          </svg>
        </span>
        <span class="brand__name">备忘录</span>
      </RouterLink>

      <RouterLink class="btn btn-primary new-btn" :to="{ name: 'note-new' }" data-tip="新建">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round">
          <path d="M12 5v14M5 12h14" />
        </svg>
        <span>新建</span>
      </RouterLink>

      <nav class="side-nav" aria-label="功能导航">
        <p class="side-nav__label">工作区</p>
        <RouterLink
          v-for="item in navItems"
          :key="item.to"
          class="side-nav__link"
          :class="{ 'is-active': item.to === activeTo }"
          :to="item.to === '/chats' ? chatNavTo : item.to"
          :data-tip="item.label"
          :aria-label="item.label"
          :aria-current="item.to === activeTo ? 'page' : undefined"
        >
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <path :d="item.icon" />
          </svg>
          <span>{{ item.label }}</span>
        </RouterLink>
      </nav>

      <div class="side-foot">
        <div ref="menuRef" class="menu-wrap">
          <button
            ref="userButtonRef"
            class="user"
            :class="{ 'menu-open': menuOpen }"
            type="button"
            :data-tip="displayName"
            :aria-expanded="menuOpen"
            aria-haspopup="menu"
            @click="menuOpen ? closeMenu() : openMenu()"
          >
            <span class="avatar avatar--sm">{{ initial }}</span>
            <span class="user__name">{{ displayName }}</span>
            <svg class="user__caret" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="m6 9 6 6 6-6" />
            </svg>
          </button>

          <!-- 挂到 body 的固定层：不受侧栏及各页面组件层叠影响，始终显示在最前面 -->
          <Teleport to="body">
            <div v-if="menuOpen" ref="menuElRef" class="menu" role="menu" :style="menuStyle">
              <RouterLink class="menu__item" :to="{ name: 'profile' }" role="menuitem" @click="closeMenu">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M4 6h16M4 12h16M4 18h16M8 4v4M16 10v4M10 16v4" />
                </svg>
                设置
              </RouterLink>
              <hr class="menu__sep" />
              <button class="menu__item menu__item--danger" type="button" role="menuitem" @click="logout">
                退出登录
              </button>
            </div>
          </Teleport>
        </div>
      </div>
    </aside>

    <main class="body">
      <RouterView />
    </main>
  </div>
</template>

<style scoped>
.shell {
  display: flex;
  min-height: 100vh;
  background: var(--bg-canvas);
}

/* 左侧全高图标条：贴屏幕左边缘，只保留图标，文字由 hover 提示承载 */
.sidebar {
  position: sticky;
  top: 0;
  /* 高于页面内的 sticky 组件，保证 hover 弹出的「笔记/文件/知识库」等标签不被覆盖；
     仍低于账户菜单（10000）与管理页弹窗（50 由弹窗自身层级保证）。 */
  z-index: 1;
  display: flex;
  flex: none;
  flex-direction: column;
  align-items: center;
  gap: var(--space-4);
  width: 64px;
  height: 100vh;
  padding: var(--space-5) var(--space-2);
  border-right: 1px solid var(--border);
  background: var(--bg);
}

/* 图标条：只保留图标，文字一律隐藏；当前页由高亮底色 + 左侧竖条标记 */
.brand__name,
.new-btn span,
.side-nav__label,
.side-nav__link span,
.user__name,
.user__caret {
  display: none;
}

.brand {
  display: grid;
  place-items: center;
  padding: 0;
  color: var(--fg);
}

.brand:hover {
  opacity: 1;
}

.brand__mark {
  display: grid;
  place-items: center;
  flex: none;
  width: 28px;
  height: 28px;
  border-radius: var(--radius);
  background: var(--accent);
  color: var(--accent-fg);
}

.brand__mark svg {
  width: 16px;
  height: 16px;
}

.new-btn {
  flex: none;
  justify-content: center;
  width: 40px;
  padding: 0;
}

.new-btn svg {
  flex: none;
  width: 16px;
  height: 16px;
}

.side-nav {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.side-nav__link {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 0;
  width: 40px;
  height: 40px;
  padding: 0;
  border-radius: var(--radius);
  color: var(--fg-muted);
  white-space: nowrap;
  transition: background-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}

.side-nav__link svg {
  flex: none;
  width: 18px;
  height: 18px;
}

.side-nav__link:hover:not(.is-active) {
  background: var(--bg-soft);
  color: var(--fg);
  opacity: 1;
}

.side-nav__link.router-link-active,
.side-nav__link.is-active {
  background: var(--accent-soft);
  color: var(--accent);
}

.side-nav__link.is-active {
  /* 左侧竖条：不 hover 也能一眼看出当前所在模块 */
  box-shadow: inset 3px 0 0 var(--accent);
}

.side-nav__link.is-active:hover {
  opacity: 1;
}

/* 侧栏不设 overflow：账户菜单与 hover 提示都从侧栏右侧弹出，任何裁剪都会切掉它们。
   导航项数量有限（4 项），无需内部滚动。 */
.side-foot {
  margin-top: auto;
  min-width: 0;
}

.menu-wrap {
  position: relative;
}

.user {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 0;
  width: 40px;
  height: 40px;
  padding: 0;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  background: var(--bg-sunken);
  color: var(--fg);
  transition: background-color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}

.user:hover {
  border-color: var(--border-strong);
  background: var(--bg-soft);
}

/* 菜单挂到 body 并固定在视口最前层，避免被页面内的 sticky / 组件覆盖 */
.menu {
  position: fixed;
  z-index: 10000;
  min-width: 168px;
  padding: 5px;
  border: 1px solid var(--border);
  border-radius: var(--radius-lg);
  background: var(--bg);
  box-shadow: var(--shadow-lg);
  animation: menu-in 0.14s var(--ease);
}

@keyframes menu-in {
  from {
    opacity: 0;
    transform: translateY(4px) scale(0.98);
  }
}

.menu__item {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  width: 100%;
  height: 32px;
  padding: 0 10px;
  border: none;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--fg);
  font-size: 14px;
  text-align: left;
  transition: background-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}

.menu__item svg {
  flex: none;
  width: 15px;
  height: 15px;
  color: var(--fg-subtle);
}

.menu__item:hover {
  background: var(--bg-soft);
  opacity: 1;
}

.menu__item--danger {
  color: var(--danger);
}

.menu__item--danger:hover {
  background: var(--danger-soft);
}

.menu__sep {
  height: 1px;
  margin: 5px 4px;
  border: none;
  background: var(--border);
}

.body {
  flex: 1;
  min-width: 0;
  padding: var(--space-8) var(--space-6) var(--space-12);
}

/* 悬停文字提示：从图标右侧由左向右滑出 */
[data-tip] {
  position: relative;
}

[data-tip]::after {
  content: attr(data-tip);
  position: absolute;
  left: calc(100% + 12px);
  top: 50%;
  z-index: 50;
  padding: 6px 10px;
  border-radius: 6px;
  background: var(--fg);
  color: var(--bg);
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
  pointer-events: none;
  opacity: 0;
  transform: translateY(-50%) translateX(-8px);
  transform-origin: left center;
  transition: opacity var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}

[data-tip]::before {
  content: '';
  position: absolute;
  left: calc(100% + 9px);
  top: 50%;
  z-index: 51;
  width: 7px;
  height: 7px;
  border-radius: 1px;
  background: var(--fg);
  pointer-events: none;
  opacity: 0;
  transform: translateY(-50%) translateX(-8px) rotate(45deg);
  transition: opacity var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}

[data-tip]:hover::after,
[data-tip]:focus-visible::after {
  opacity: 1;
  transform: translateY(-50%) translateX(0);
}

[data-tip]:hover::before,
[data-tip]:focus-visible::before {
  opacity: 1;
  transform: translateY(-50%) translateX(0) rotate(45deg);
}

/* 账户菜单展开时隐藏头像提示，避免与菜单重叠 */
.user.menu-open::after,
.user.menu-open::before {
  display: none;
}

@media (max-width: 640px) {
  .body {
    padding: var(--space-6) var(--space-4) var(--space-10);
  }
}
</style>
