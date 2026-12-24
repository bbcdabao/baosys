<template>
  <svg
    v-if="brand === 'qwen'"
    class="model-brand-icon"
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    aria-hidden="true"
  >
    <defs>
      <linearGradient
        :id="qwenGradId"
        x1="3"
        y1="3"
        x2="21"
        y2="21"
        gradientUnits="userSpaceOnUse"
      >
        <stop
          offset="0%"
          stop-color="#615CED"
        />
        <stop
          offset="100%"
          stop-color="#8B5CF6"
        />
      </linearGradient>
    </defs>
    <path
      d="M12 2L14.8 7.2L20.6 7L17.6 12L20.6 17L14.8 16.8L12 22L9.2 16.8L3.4 17L6.4 12L3.4 7L9.2 7.2L12 2Z"
      :fill="`url(#${qwenGradId})`"
    />
    <polygon
      points="12,8.4 15.1,10.2 15.1,13.8 12,15.6 8.9,13.8 8.9,10.2"
      fill="#FFFFFF"
    />
  </svg>

  <svg
    v-else-if="brand === 'deepseek'"
    class="model-brand-icon"
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    aria-hidden="true"
  >
    <path
      d="M21.2 12.9C21.2 8.7 17.8 5.6 13.4 5.6C10.5 5.6 8.1 7.1 6.7 9.4C5.5 8.5 4.4 7.3 3.9 5.9C3.7 5.4 3 5.5 2.9 6C2.6 7.5 3 9.1 4.1 10.4C3.2 10.6 2.4 11.1 1.9 11.8C1.6 12.2 2 12.8 2.5 12.7C3.8 12.5 5 12.9 5.8 13.7C6.8 16.5 9.6 18.4 13.1 18.4C17.8 18.4 21.2 16.2 21.2 12.9Z"
      fill="#4D6BFE"
    />
    <circle
      cx="16.4"
      cy="11.2"
      r="1.25"
      fill="#FFFFFF"
    />
    <path
      d="M14.2 14.4C15.5 15.2 17.4 15.1 18.7 14.1"
      stroke="#FFFFFF"
      stroke-width="1.4"
      stroke-linecap="round"
    />
  </svg>

  <svg
    v-else-if="brand === 'zhipu'"
    class="model-brand-icon"
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    aria-hidden="true"
  >
    <defs>
      <linearGradient
        :id="zhipuGradId"
        x1="2"
        y1="2"
        x2="22"
        y2="22"
        gradientUnits="userSpaceOnUse"
      >
        <stop
          offset="0%"
          stop-color="#3B82F6"
        />
        <stop
          offset="100%"
          stop-color="#2546F0"
        />
      </linearGradient>
    </defs>
    <rect
      x="2.5"
      y="2.5"
      width="19"
      height="19"
      rx="5"
      :fill="`url(#${zhipuGradId})`"
    />
    <path
      d="M7.5 7.5H16.5L8.2 16.5H16.5"
      stroke="#FFFFFF"
      stroke-width="2.3"
      stroke-linecap="round"
      stroke-linejoin="round"
    />
  </svg>

  <svg
    v-else-if="brand === 'ollama'"
    class="model-brand-icon"
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    aria-hidden="true"
  >
    <path
      d="M7.8 9.2V4.8C7.8 3.6 8.6 2.8 9.6 2.8C10.5 2.8 11.2 3.5 11.3 4.5L11.6 7.4C11.9 7.35 12.1 7.35 12.4 7.4L12.7 4.5C12.8 3.5 13.5 2.8 14.4 2.8C15.4 2.8 16.2 3.6 16.2 4.8V9.2C17.8 10.3 18.8 12.2 18.8 14.3C18.8 17.9 15.8 20.6 12 20.6C8.2 20.6 5.2 17.9 5.2 14.3C5.2 12.2 6.2 10.3 7.8 9.2Z"
      stroke="currentColor"
      stroke-width="1.75"
      stroke-linejoin="round"
    />
    <circle
      cx="9.6"
      cy="13.2"
      r="1.05"
      fill="currentColor"
    />
    <circle
      cx="14.4"
      cy="13.2"
      r="1.05"
      fill="currentColor"
    />
    <path
      d="M10.4 16.2C10.9 16.8 11.5 17 12 17C12.5 17 13.1 16.8 13.6 16.2"
      stroke="currentColor"
      stroke-width="1.5"
      stroke-linecap="round"
    />
  </svg>

  <svg
    v-else
    class="model-brand-icon"
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    aria-hidden="true"
  >
    <path
      d="M4.5 9.5H8L12.8 5.6C13.3 5.2 14 5.5 14 6.2V17.8C14 18.5 13.3 18.8 12.8 18.4L8 14.5H4.5C3.7 14.5 3 13.8 3 13V11C3 10.2 3.7 9.5 4.5 9.5Z"
      fill="#0EA5E9"
    />
    <path
      d="M16.8 9.1C17.8 10.1 18.3 11 18.3 12C18.3 13 17.8 13.9 16.8 14.9"
      stroke="#0EA5E9"
      stroke-width="1.8"
      stroke-linecap="round"
    />
    <path
      d="M19.2 6.8C20.7 8.2 21.5 10 21.5 12C21.5 14 20.7 15.8 19.2 17.2"
      stroke="#0EA5E9"
      stroke-width="1.8"
      stroke-linecap="round"
    />
  </svg>
</template>

<script setup lang="ts">
import { useId } from 'vue'

export type ModelBrand = 'qwen' | 'deepseek' | 'zhipu' | 'ollama' | 'browser-voice'

withDefaults(
  defineProps<{
    brand: ModelBrand
    size?: number
  }>(),
  {
    size: 14
  }
)

const uid = useId()
const qwenGradId = `qwen-grad-${uid}`
const zhipuGradId = `zhipu-grad-${uid}`
</script>

<style scoped>
.model-brand-icon {
  display: inline-block;
  flex-shrink: 0;
  vertical-align: middle;
}
</style>
