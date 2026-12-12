import type { LabWorkItem } from "@/api/types";

/** Where a test stands for the patient: sample still to give, sample given (results not ready), results ready; or cancelled by the lab. */
export type WorkStage = "NEW" | "COLLECTED" | "READY" | "CANCELLED";
export type StageFilter = "ALL" | WorkStage;

export const STAGE_FILTERS: StageFilter[] = ["ALL", "NEW", "COLLECTED", "READY", "CANCELLED"];

/** Values being entered (DRAFT) mean the lab has the sample, even if nobody pressed "Olindi". */
export function workStage(w: Pick<LabWorkItem, "status" | "collectedAt">): WorkStage {
  if (w.status === "READY") return "READY";
  if (w.status === "CANCELLED") return "CANCELLED";
  if (w.status === "DRAFT" || w.collectedAt) return "COLLECTED";
  return "NEW";
}

export function matchesStage(w: Pick<LabWorkItem, "status" | "collectedAt">, filter: StageFilter): boolean {
  return filter === "ALL" || workStage(w) === filter;
}
