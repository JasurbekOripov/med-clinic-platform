import type { FormRow, ReferenceRange } from "@/api/types";
import { uuid } from "./uuid";

/** "0,5" and "0.5" both mean one half (comma is common on Uzbek and Russian keyboards); anything else is empty. */
export function parseDecimal(v: string): number | null {
  const clean = v.replace(",", ".").trim();
  if (clean === "" || clean === "-" || clean === ".") return null;
  const n = Number(clean);
  return Number.isFinite(n) ? n : null;
}

const NUM = String.raw`-?\d+(?:[.,]\d+)?`;
const BETWEEN = new RegExp(String.raw`^(${NUM})\s*[-–—]\s*(${NUM})$`);
const AT_MOST = new RegExp(String.raw`^(?:<=?|≤|до)\s*(${NUM})$`, "i");
const AT_LEAST = new RegExp(String.raw`^(?:>=?|≥|от)\s*(${NUM})$`, "i");

export type RangeValue = Pick<ReferenceRange, "low" | "high" | "text">;

/**
 * The norm as the lab writes it: "130 - 160", "0,85 – 1,05", "≤ 5", "> 10"; "-" or empty means no norm; anything
 * else ("manfiy", "1:40 gacha") is kept as printed text without ↑/↓ checking.
 */
export function parseRangeText(input: string): RangeValue {
  const s = input.trim();
  if (s === "" || /^[-–—.]$/.test(s)) return { low: null, high: null, text: null };
  let m = BETWEEN.exec(s);
  if (m) return { low: parseDecimal(m[1]!), high: parseDecimal(m[2]!), text: null };
  m = AT_MOST.exec(s);
  if (m) return { low: null, high: parseDecimal(m[1]!), text: null };
  m = AT_LEAST.exec(s);
  if (m) return { low: parseDecimal(m[1]!), high: null, text: null };
  return { low: null, high: null, text: s.slice(0, 60) };
}

const comma = (n: number) => String(n).replace(".", ",");

export function formatRangeText(r: Partial<RangeValue>): string {
  if (r.text) return r.text;
  if (r.low != null && r.high != null) return `${comma(r.low)} - ${comma(r.high)}`;
  if (r.high != null) return `≤ ${comma(r.high)}`;
  if (r.low != null) return `≥ ${comma(r.low)}`;
  return "";
}

/** Decimals a row's results are printed with: as many as its norms use (0,108–0,282 → 3), so 0,240 stays 0,240. */
export function decimalsOf(ranges: Pick<ReferenceRange, "low" | "high">[]): number {
  const places = (n: number | null | undefined) => (n == null ? 0 : (String(n).split(".")[1]?.length ?? 0));
  return Math.min(4, Math.max(0, ...ranges.flatMap((r) => [places(r.low), places(r.high)])));
}

/** "Erkak.", "мужчины", "M" → men; "Ayol", "женщины", "F" → women; anything else → everyone. */
export function sexFromLabel(label: string): ReferenceRange["sex"] {
  const s = label.trim().toLowerCase().replace(/[.\s]+$/, "");
  if (/^(erk|муж|эрк|male|m$|м$)/.test(s)) return "MALE";
  if (/^(ayol|жен|аёл|female|f$|ж$|w$)/.test(s)) return "FEMALE";
  return "ANY";
}

export function newRange(patch: Partial<ReferenceRange> = {}): ReferenceRange {
  return { kind: "NORMAL", sex: "ANY", state: "NONE", ageFrom: null, ageTo: null, low: null, high: null, text: null, ...patch };
}

const EMPTY = /^[-–—.]?$/;

/**
 * Rows copied from Excel (or any table): one line per row, cells separated by tabs (or ";").
 * - 1 cell: a section heading;
 * - 2–3 cells: name, unit[, norm];
 * - 4+ cells: name, unit, whom the norm is for ("Erkak."), norm.
 * The same name on consecutive lines adds another norm to that row (e.g. one line for men, one for women).
 */
export function parsePastedRows(text: string): FormRow[] {
  const rows: FormRow[] = [];
  for (const line of text.split(/\r?\n/)) {
    if (!line.trim()) continue;
    const cells = (line.includes("\t") ? line.split("\t") : line.split(";")).map((c) => c.trim());
    while (cells.length > 1 && cells[cells.length - 1] === "") cells.pop();
    const name = cells[0]!.slice(0, 200);
    if (!name) continue;
    if (cells.length === 1) {
      rows.push({ id: uuid(), kind: "HEADER", name, unit: null, decimals: 0, options: [], normalPositive: false, ranges: [], columnNorms: {} });
      continue;
    }
    const unit = EMPTY.test(cells[1]!) ? null : cells[1]!.slice(0, 30);
    const who = cells.length >= 4 ? cells[2]! : "";
    const norm = cells.length >= 4 ? cells[3]! : cells[2] ?? "";
    const value = parseRangeText(norm);
    const hasNorm = value.low != null || value.high != null || value.text != null;
    const range = hasNorm ? [newRange({ ...value, sex: sexFromLabel(who) })] : [];
    const last = rows[rows.length - 1];
    if (last && last.kind === "NUMBER" && last.name === name) {
      last.ranges.push(...range);
      continue;
    }
    rows.push({ id: uuid(), kind: "NUMBER", name, unit, decimals: 0, options: [], normalPositive: false, ranges: range, columnNorms: {} });
  }
  return rows;
}
