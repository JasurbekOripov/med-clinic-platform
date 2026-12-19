import type { FormRow, RowValue } from "@/api/types";

type ColumnRef = { id: string };

/** A norm meaning "absent" ("abs"): the result a text row gets when the lab leaves it empty (owner, 2026-12-19). */
const ABSENT = /^abs\.?$/i;
const absentNorm = (norm: string | null | undefined): string | undefined => {
  const text = norm?.trim();
  return text && ABSENT.test(text) ? text : undefined;
};

/**
 * A new analysis opens with each text row's default result, so the lab changes only what it found: the row's own
 * default, or else "abs" where the norm is "abs" (per column when each column has its own norm). Only rows and cells
 * still empty are filled; a value already there is never replaced.
 */
export function withDefaults(rows: readonly FormRow[], columns: readonly ColumnRef[], values: Readonly<Record<string, RowValue>>): Record<string, RowValue> {
  const out: Record<string, RowValue> = { ...values };
  for (const row of rows) {
    if (row.kind !== "TEXT") continue;
    const own = row.defaultText?.trim() || undefined;
    const current = out[row.id];
    if (columns.length === 0) {
      const text = own ?? absentNorm(row.normalText);
      if (text && !current?.text) out[row.id] = { ...current, text };
      continue;
    }
    const cells = { ...(current?.cells ?? {}) };
    let changed = false;
    for (const c of columns) {
      const text = own ?? absentNorm(row.columnNorms?.[c.id]);
      if (text && !cells[c.id]) {
        cells[c.id] = text;
        changed = true;
      }
    }
    if (changed) out[row.id] = { ...current, cells };
  }
  return out;
}
