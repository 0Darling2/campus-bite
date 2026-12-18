/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_GATEWAY_TARGET?: string
  readonly VITE_BASE_PATH?: string
  readonly VITE_API_BASE?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}

declare module '*.vue' {
  import type { DefineComponent } from 'vue'
  const component: DefineComponent<{}, {}, any>
  export default component
}
