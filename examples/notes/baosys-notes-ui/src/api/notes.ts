import type { SystemDefinition } from '@baosys/common-ui/pages'
import { get, post } from '@/utils/request'

export interface CurrentUser {
  userId: number
  username: string
  displayName: string
  permissions: string[]
}

export interface NoteItem {
  id: number
  ownerAccountId: number
  title: string
  content: string
  createdAt: string
}

export interface CreateNotePayload {
  title: string
  content: string
}

export const getCurrentUser = (): Promise<CurrentUser> =>
  get<CurrentUser>('/api/baosys-manager/v1/users/me')

export const getSystemCatalog = (): Promise<SystemDefinition[]> =>
  get<SystemDefinition[]>('/api/baosys-manager/v1/systems')

export const listNotes = (): Promise<NoteItem[]> => get<NoteItem[]>('/api/baosys-notes/v1/notes')

export const createNote = (payload: CreateNotePayload): Promise<NoteItem> =>
  post<NoteItem, CreateNotePayload>('/api/baosys-notes/v1/notes', payload)
