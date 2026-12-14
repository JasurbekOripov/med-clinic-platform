import type { FormRow, RowValue } from "@/api/types";

type ColumnRef = { id: string };

/**
 * A new analysis opens with each text row's default result ("abs" in a smear), so the lab changes only what it found.
 * Only rows and cells still empty are filled; a value already there is never replaced.
 */
export function withDefaults(rows: readonly FormRow[], columns: readonly ColumnRef[], values: Readonly<Record<string, RowValue>>): Record<string, RowValue> {
  const out: Record<string, RowValue> = { ...values };
  for (const row of rows) {
    const text = row.kind === "TEXT" ? row.defaultText?.trim() : undefined;
    if (!text) continue;
    const current = out[row.id];
    if (columns.length === 0) {
      if (!current?.text) out[row.id] = { ...current, text };
      continue;
    }
    const cells = { ...(current?.cells ?? {}) };
    for (const c of columns) if (!cells[c.id]) cells[c.id] = text;
    out[row.id] = { ...current, cells };
  }
  return out;
}
