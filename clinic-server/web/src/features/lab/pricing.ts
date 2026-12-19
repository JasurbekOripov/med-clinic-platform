import type { FormRow, LabPricesRequest, LabTemplate } from "@/api/types";

/**
 * A form's prices in the editor. The lab chooses per form (owner's decision, 2026-12-19, after showing the clinic's
 * paper price list): FORM — one price for the whole form (a blood count, a coagulogram); ROWS — a price on each test
 * (Albumin, Glyukoza, ALT …; a price on a heading sells every row under it; a row left empty is not sold on its own).
 * A form linked by hand to several services shows no price until the lab enters one.
 */
export type Pricing = { mode: "FORM" | "ROWS"; formPrice: number | null; rowPrices: Record<string, number | null> };

export function pricingOf(t?: Pick<LabTemplate, "priceMode" | "prices" | "services">): Pricing {
  if (!t) return { mode: "FORM", formPrice: null, rowPrices: {} };
  if (t.priceMode === "ROWS") {
    const rowPrices: Record<string, number | null> = {};
    for (const p of t.prices) if (p.priceRow) rowPrices[p.priceRow] = p.price ?? null;
    return { mode: "ROWS", formPrice: null, rowPrices };
  }
  // Already one price: a form priced as a whole, or one service linked by hand to the whole form (the server reuses it).
  const whole = t.priceMode === "FORM" || (t.priceMode == null && t.services.length === 1 && t.services[0]?.rowIds == null);
  return { mode: "FORM", formPrice: whole ? (t.prices[0]?.price ?? null) : null, rowPrices: {} };
}

/**
 * What to send to the prices endpoint after the form is saved; null = nothing to send. A form already priced per test
 * always sends, so a price taken away takes that test off sale.
 */
export function pricesRequest(p: Pricing, rows: FormRow[], wasRows: boolean, version: number): LabPricesRequest | null {
  if (p.mode === "FORM") return p.formPrice == null ? null : { mode: "FORM", formPrice: p.formPrice, rowPrices: {}, version };
  const ids = new Set(rows.map((r) => r.id));
  const rowPrices: Record<string, number> = {};
  for (const [id, price] of Object.entries(p.rowPrices)) if (price != null && ids.has(id)) rowPrices[id] = price;
  if (Object.keys(rowPrices).length === 0 && !wasRows) return null;
  return { mode: "ROWS", rowPrices, version };
}

/** Whether the lab typed a real price (above 0) anywhere: the first one switches a new form on. */
export function hasPrice(p: Pricing): boolean {
  return p.mode === "FORM" ? (p.formPrice ?? 0) > 0 : Object.values(p.rowPrices).some((x) => (x ?? 0) > 0);
}

/** Sum of the row prices: what the whole form costs when every test is ordered. */
export function totalOf(p: Pricing, rows: FormRow[]): number {
  return rows.reduce((sum, r) => sum + (p.rowPrices[r.id] ?? 0), 0);
}
