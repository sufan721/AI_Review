<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { UserBrief } from '../../types/message'

const props = withDefaults(
  defineProps<{
    user: UserBrief
    size?: 'sm' | 'md'
  }>(),
  { size: 'md' },
)

/**
 * 后端 UserBriefVO 只序列化 id / username / nickname / avatarUrl，
 * displayName() 是普通方法不会出现在 JSON 里，因此这里必须自己兜底。
 */
const name = computed(() => {
  const value = props.user.displayName || props.user.nickname || props.user.username || '用户'
  return value.trim() || '用户'
})

const initial = computed(() => name.value.slice(0, 1).toUpperCase())

// 图片 404 / 跨域失败时回退首字母，避免破图或问号
const imageFailed = ref(false)
watch(
  () => props.user.avatarUrl,
  () => {
    imageFailed.value = false
  },
)

const avatarUrl = computed(() => {
  const url = props.user.avatarUrl?.trim()
  return url !== undefined && url !== '' && !imageFailed.value ? url : ''
})
</script>

<template>
  <span class="user-avatar" :class="`user-avatar--${size}`" :title="name">
    <img v-if="avatarUrl !== ''" :src="avatarUrl" :alt="name" @error="imageFailed = true" />
    <span v-else aria-hidden="true">{{ initial }}</span>
  </span>
</template>

<style scoped>
.user-avatar {
  flex: none;
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: var(--radius-pill);
  overflow: hidden;
  background: var(--bg-sunken);
  color: var(--fg);
  font-size: 15px;
  font-weight: 600;
  line-height: 1;
  user-select: none;
}
.user-avatar--sm {
  width: 28px;
  height: 28px;
  font-size: 13px;
}
.user-avatar img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
</style>
