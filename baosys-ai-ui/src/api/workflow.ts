import { AI_API_PREFIX } from '@/constants/api'
import type {
  CreateWorkflowPayload,
  DryRunWorkflowPayload,
  UpdateWorkflowDraftPayload,
  WorkflowDetailItem,
  WorkflowDryRunResult,
  WorkflowRunDetailItem,
  WorkflowRunSummaryItem,
  WorkflowSummaryItem,
  WorkflowValidationResult,
  WorkflowVersionItem
} from '@/types/workflow'
import { get, post, put, remove } from '@/utils/request'

export const listWorkflows = (keyword?: string): Promise<WorkflowSummaryItem[]> =>
  get(`${AI_API_PREFIX}/workflows`, keyword ? { keyword } : undefined)

export const getWorkflow = (id: number): Promise<WorkflowDetailItem> =>
  get(`${AI_API_PREFIX}/workflows/${id}`)

export const createWorkflow = (payload: CreateWorkflowPayload): Promise<WorkflowDetailItem> =>
  post(`${AI_API_PREFIX}/workflows`, payload)

export const updateWorkflowDraft = (
  id: number,
  payload: UpdateWorkflowDraftPayload
): Promise<WorkflowDetailItem> => put(`${AI_API_PREFIX}/workflows/${id}`, payload)

export const deleteWorkflow = (id: number): Promise<void> =>
  remove(`${AI_API_PREFIX}/workflows/${id}`)

export const validateWorkflow = (id: number): Promise<WorkflowValidationResult> =>
  post(`${AI_API_PREFIX}/workflows/${id}/validate`, {})

export const publishWorkflow = (id: number, changeSummary?: string): Promise<WorkflowVersionItem> =>
  post(`${AI_API_PREFIX}/workflows/${id}/publish`, { changeSummary: changeSummary || '' })

export const listWorkflowVersions = (id: number): Promise<WorkflowVersionItem[]> =>
  get(`${AI_API_PREFIX}/workflows/${id}/versions`)

export const rollbackWorkflow = (
  id: number,
  targetVersion: number,
  changeSummary?: string
): Promise<WorkflowVersionItem> =>
  post(`${AI_API_PREFIX}/workflows/${id}/rollback`, {
    targetVersion,
    changeSummary: changeSummary || ''
  })

export const dryRunWorkflow = (
  id: number,
  payload: DryRunWorkflowPayload
): Promise<WorkflowDryRunResult> =>
  post(`${AI_API_PREFIX}/workflows/${id}/dry-run`, payload, { timeout: 90_000 })

export const importPresetWorkflows = (): Promise<WorkflowSummaryItem[]> =>
  post(`${AI_API_PREFIX}/workflows/presets/import`, {})

export const createWorkflowFromTemplate = (
  templateId: number,
  autoPublish = false
): Promise<WorkflowDetailItem> =>
  post(`${AI_API_PREFIX}/workflows/from-template/${templateId}?autoPublish=${autoPublish}`, {})

export const listWorkflowRuns = (params?: {
  workflowId?: number
  workflowCode?: string
  status?: string
  dryRun?: boolean
  limit?: number
}): Promise<WorkflowRunSummaryItem[]> => get(`${AI_API_PREFIX}/workflows/runs`, params)

export const getWorkflowRunDetail = (runId: number): Promise<WorkflowRunDetailItem> =>
  get(`${AI_API_PREFIX}/workflows/runs/${runId}`)
