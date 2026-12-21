import { AI_API_PREFIX } from '@/constants/api'
import type {
  CreateKnowledgeBasePayload,
  KnowledgeBaseItem,
  KnowledgeChunkItem,
  KnowledgeDocumentItem,
  KnowledgeSearchPayload,
  KnowledgeSearchResult,
  KnowledgeVisibilityScope,
  UpdateKnowledgeBasePayload,
  UploadKnowledgeTextPayload
} from '@/types/knowledge'
import { get, post, put, remove } from '@/utils/request'

export const listKnowledgeBases = (keyword?: string): Promise<KnowledgeBaseItem[]> =>
  get(`${AI_API_PREFIX}/knowledge-bases`, keyword ? { keyword } : undefined)

export const createKnowledgeBase = (
  payload: CreateKnowledgeBasePayload
): Promise<KnowledgeBaseItem> => post(`${AI_API_PREFIX}/knowledge-bases`, payload)

export const updateKnowledgeBase = (
  id: number,
  payload: UpdateKnowledgeBasePayload
): Promise<KnowledgeBaseItem> => put(`${AI_API_PREFIX}/knowledge-bases/${id}`, payload)

export const deleteKnowledgeBase = (id: number): Promise<void> =>
  remove(`${AI_API_PREFIX}/knowledge-bases/${id}`)

export const listKnowledgeDocuments = (kbId: number): Promise<KnowledgeDocumentItem[]> =>
  get(`${AI_API_PREFIX}/knowledge-bases/${kbId}/documents`)

export const createTextKnowledgeDocument = (
  kbId: number,
  payload: UploadKnowledgeTextPayload
): Promise<KnowledgeDocumentItem> =>
  post(`${AI_API_PREFIX}/knowledge-bases/${kbId}/documents/text`, payload, { timeout: 60_000 })

export const uploadKnowledgeDocumentFile = (
  kbId: number,
  file: File,
  options: {
    title?: string
    visibilityScope?: KnowledgeVisibilityScope | null
    requiredPermission?: string | null
  } = {}
): Promise<KnowledgeDocumentItem> => {
  const formData = new FormData()
  formData.append('file', file)
  if (options.title?.trim()) formData.append('title', options.title.trim())
  if (options.visibilityScope) formData.append('visibilityScope', options.visibilityScope)
  if (options.requiredPermission?.trim()) {
    formData.append('requiredPermission', options.requiredPermission.trim())
  }
  return post(`${AI_API_PREFIX}/knowledge-bases/${kbId}/documents/upload`, formData, {
    timeout: 90_000,
    headers: { 'Content-Type': undefined }
  })
}

export const reindexKnowledgeDocument = (
  kbId: number,
  docId: number
): Promise<KnowledgeDocumentItem> =>
  post(
    `${AI_API_PREFIX}/knowledge-bases/${kbId}/documents/${docId}/reindex`,
    {},
    { timeout: 90_000 }
  )

export const deleteKnowledgeDocument = (kbId: number, docId: number): Promise<void> =>
  remove(`${AI_API_PREFIX}/knowledge-bases/${kbId}/documents/${docId}`)

export const listKnowledgeChunks = (
  kbId: number,
  docId: number,
  limit = 100
): Promise<KnowledgeChunkItem[]> =>
  get(`${AI_API_PREFIX}/knowledge-bases/${kbId}/documents/${docId}/chunks`, { limit })

export const searchKnowledgeBases = (
  payload: KnowledgeSearchPayload
): Promise<KnowledgeSearchResult> =>
  post(`${AI_API_PREFIX}/knowledge-bases/search`, payload, { timeout: 45_000 })
