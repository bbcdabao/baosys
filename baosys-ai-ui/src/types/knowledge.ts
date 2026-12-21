export type KnowledgeVisibilityScope = 'ALL_AI_USERS' | 'PERMISSION_REQUIRED' | 'OWNER_ONLY'

export type KnowledgeDocumentStatus = 'PENDING' | 'INDEXING' | 'READY' | 'FAILED'

export interface KnowledgeBaseItem {
  id: number
  kbCode: string
  name: string
  description: string
  embeddingModelId: number | null
  rerankModelId: number | null
  embeddingDim: number | null
  chunkSize: number
  chunkOverlap: number
  visibilityScope: KnowledgeVisibilityScope
  requiredPermission: string | null
  enabled: boolean
  documentCount: number
  chunkCount: number
  createdBy: number
  createdAt: string
  updatedAt: string
}

export interface CreateKnowledgeBasePayload {
  kbCode: string
  name: string
  description?: string
  embeddingModelId?: number | null
  rerankModelId?: number | null
  chunkSize?: number
  chunkOverlap?: number
  visibilityScope?: KnowledgeVisibilityScope
  requiredPermission?: string | null
  enabled?: boolean
}

export interface UpdateKnowledgeBasePayload {
  name: string
  description?: string
  embeddingModelId?: number | null
  rerankModelId?: number | null
  chunkSize?: number
  chunkOverlap?: number
  visibilityScope?: KnowledgeVisibilityScope
  requiredPermission?: string | null
  enabled?: boolean
}

export interface KnowledgeDocumentItem {
  id: number
  knowledgeBaseId: number
  title: string
  fileName: string
  mimeType: string
  fileSizeBytes: number
  status: KnowledgeDocumentStatus
  errorMessage: string | null
  chunkCount: number
  visibilityScope: KnowledgeVisibilityScope | null
  requiredPermission: string | null
  createdBy: number
  createdAt: string
  updatedAt: string
}

export interface UploadKnowledgeTextPayload {
  title: string
  fileName?: string
  content: string
  visibilityScope?: KnowledgeVisibilityScope | null
  requiredPermission?: string | null
}

export interface KnowledgeChunkItem {
  id: number
  knowledgeBaseId: number
  documentId: number
  chunkIndex: number
  sectionTitle: string | null
  content: string
  tokenEstimate: number
  embeddingDim: number | null
  metadata: Record<string, unknown>
  createdAt: string
}

export interface KnowledgeCitation {
  index: number
  knowledgeBaseId: number
  knowledgeBaseName: string
  documentId: number
  documentTitle: string
  chunkId: number
  chunkIndex: number
  sectionTitle: string | null
  snippet: string
  score: number
}

export interface KnowledgeSearchPayload {
  query: string
  knowledgeBaseIds?: number[]
  topK?: number
  useRerank?: boolean
}

export interface KnowledgeSearchResult {
  query: string
  engine: string
  latencyMs: number
  hits: KnowledgeCitation[]
}
