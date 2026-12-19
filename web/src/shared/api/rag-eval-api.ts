import { apiJson } from '@/shared/api/http'
import type {
  RagEvalCaseView,
  RagEvalDatasetView,
  RagEvalRunDetail,
  RagEvalRunSummary,
} from '@/shared/types/api.types'

/** 用户端 RAG 评测接口（/api/rag-eval）。全部按登录用户的 tenant + user 归属。 */

export function listRagEvalDatasets(): Promise<RagEvalDatasetView[]> {
  return apiJson<RagEvalDatasetView[]>('/api/rag-eval/datasets')
}

export function createRagEvalDataset(name: string, description: string): Promise<RagEvalDatasetView> {
  return apiJson<RagEvalDatasetView>('/api/rag-eval/datasets', {
    method: 'POST',
    body: JSON.stringify({ name, description }),
  })
}

export function updateRagEvalDataset(
  datasetId: string,
  name: string,
  description: string,
): Promise<RagEvalDatasetView> {
  return apiJson<RagEvalDatasetView>(`/api/rag-eval/datasets/${encodeURIComponent(datasetId)}`, {
    method: 'PUT',
    body: JSON.stringify({ name, description }),
  })
}

export function deleteRagEvalDataset(datasetId: string): Promise<void> {
  return apiJson<void>(`/api/rag-eval/datasets/${encodeURIComponent(datasetId)}`, { method: 'DELETE' })
}

export function listRagEvalCases(datasetId: string): Promise<RagEvalCaseView[]> {
  return apiJson<RagEvalCaseView[]>(
    `/api/rag-eval/datasets/${encodeURIComponent(datasetId)}/cases`,
  )
}

export interface RagEvalCaseInput {
  question: string
  expectedAnswer: string
  expectedDocIds: string[]
  category: string
}

export function createRagEvalCase(
  datasetId: string,
  input: RagEvalCaseInput,
): Promise<RagEvalCaseView> {
  return apiJson<RagEvalCaseView>(
    `/api/rag-eval/datasets/${encodeURIComponent(datasetId)}/cases`,
    {
      method: 'POST',
      body: JSON.stringify(input),
    },
  )
}

export function updateRagEvalCase(
  caseId: string,
  input: RagEvalCaseInput,
): Promise<RagEvalCaseView> {
  return apiJson<RagEvalCaseView>(`/api/rag-eval/cases/${encodeURIComponent(caseId)}`, {
    method: 'PUT',
    body: JSON.stringify(input),
  })
}

export function deleteRagEvalCase(caseId: string): Promise<void> {
  return apiJson<void>(`/api/rag-eval/cases/${encodeURIComponent(caseId)}`, { method: 'DELETE' })
}

/** 发起评测：立即返回运行汇总（evalRunId、totalCases 等），后台逐题执行。 */
export function startRagEvalRun(datasetId: string, judgeModel: string): Promise<RagEvalRunSummary> {
  return apiJson<RagEvalRunSummary>('/api/rag-eval/runs', {
    method: 'POST',
    body: JSON.stringify({ datasetId, judgeModel }),
  })
}

export function listRagEvalRuns(): Promise<RagEvalRunSummary[]> {
  return apiJson<RagEvalRunSummary[]>('/api/rag-eval/runs')
}

export function getRagEvalRun(evalRunId: string): Promise<RagEvalRunDetail> {
  return apiJson<RagEvalRunDetail>(`/api/rag-eval/runs/${encodeURIComponent(evalRunId)}`)
}

/** 人工改判：passed 为 true/false 覆盖自动结果，null 恢复自动结果。 */
export function overrideRagEvalItem(
  evalRunId: string,
  itemId: string,
  passed: boolean | null,
): Promise<RagEvalRunDetail> {
  return apiJson<RagEvalRunDetail>(
    `/api/rag-eval/runs/${encodeURIComponent(evalRunId)}/items/${encodeURIComponent(itemId)}/override`,
    {
      method: 'PUT',
      body: JSON.stringify({ passed }),
    },
  )
}
