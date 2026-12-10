export type NavItem = {
  label: string
  to: string
  icon: string
}

/**
 * 当前路径是否属于某个导航项（含它的子路由）。
 *
 * 不能只依赖 RouterLink 的 router-link-active：问答路由是 /chats/:id?，
 * 导航项写的是 /chats，Vue Router 会比较可选参数，/chats/11 这类详情页
 * 不会被判为 active，侧栏就完全没有「当前页」标记。
 */
export function isNavActive(path: string, to: string): boolean {
  return path === to || path.startsWith(`${to}/`)
}

/** 返回当前应当标记的导航项，设置页等不在主导航里的页面返回 null。 */
export function activeNavTo(path: string, items: Pick<NavItem, 'to'>[]): string | null {
  return items.find((item) => isNavActive(path, item.to))?.to ?? null
}

/**
 * 「问答」导航项的实际目标。问答路由是 /chats/:id?，页面总会把地址补成 /chats/:id；
 * 若导航项写死 /chats，点当前所在模块会变成一次真实导航（/chats/11 → /chats →
 * 再被问答页 replace 回来），白白重载会话导致界面闪一下。带上当前 id 才是同地址导航。
 */
export function chatNavTarget(path: string, id: unknown): string {
  if (!isNavActive(path, '/chats')) return '/chats'
  const raw = Array.isArray(id) ? id[0] : id
  return raw === undefined || raw === null || raw === '' ? '/chats' : `/chats/${String(raw)}`
}
