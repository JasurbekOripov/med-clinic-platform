import type { LabFlag, LabResultRow } from "@/api/types";

/**
 * Live flag while the lab worker types, using the bounds the server chose for this patient (sex, age, state).
 * Mirrors the server's evaluator: critical limits first, then the normal range; the saved flag comes from the server.
 */
export function liveFlag(row: Pick<LabResultRow, "normalLow" | "normalHigh" | "criticalLow" | "criticalHigh">, value: number | null): LabFlag | null {
  if (value === null) return null;
  if (row.criticalLow != null && value < row.criticalLow) return "CRITICAL_LOW";
  if (row.criticalHigh != null && value > row.criticalHigh) return "CRITICAL_HIGH";
  if (row.normalLow == null && row.normalHigh == null) return "NO_RANGE";
  if (row.normalLow != null && value < row.normalLow) return "LOW";
  if (row.normalHigh != null && value > row.normalHigh) return "HIGH";
  return "NORMAL";
}

/** Arrow printed next to a value. */
export function flagMark(flag: LabFlag | null | undefined): string {
  switch (flag) {
    case "LOW":
      return "↓";
    case "HIGH":
      return "↑";
    case "CRITICAL_LOW":
      return "↓↓";
    case "CRITICAL_HIGH":
      return "↑↑";
    case "ABNORMAL":
      return "!";
    default:
      return "";
  }
}

export const isAbnormal = (flag: LabFlag | null | undefined) => flag != null && flag !== "NORMAL" && flag !== "NO_RANGE";
export const isCritical = (flag: LabFlag | null | undefined) => flag === "CRITICAL_LOW" || flag === "CRITICAL_HIGH";

/**
 * A number with at least the row's decimals, but never fewer than were typed: 9.45 in a 1-decimal row stays 9.45
 * (rounding a lab value away would change the result).
 */
export function formatValue(value: number, decimals: number): string {
  const text = String(value);
  const typed = text.includes("e") ? 0 : (text.split(".")[1]?.length ?? 0);
  return decimalComma(value.toFixed(Math.min(Math.max(decimals, typed), 10)));
}

/** Uzbek and Russian lab forms write decimals with a comma: 6,85. */
export const decimalComma = (s: string) => s.replace(".", ",");
