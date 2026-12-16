import type { FormRow, LabPricesRequest, LabTemplate, PriceMode } from "@/api/types";

/**
 * How the form editor holds a form's prices. FORM: one price for the whole form; ROWS: a price per row or heading
 * (empty = not sold on its own); LINKS: services linked by hand from the price list (forms made before 2026-12).
 */
export type Pricing = { mode: PriceMode | "LINKS"; formPrice: number | null; rowPrices: Record<string, number | null> };

export function pricingOf(t?: Pick<LabTemplate, "priceMode" | "prices" | "services">): Pricing {
  if (!t) return { mode: "FORM", formPrice: null, rowPrices: {} };
  if (!t.priceMode) {
    // One service linked by hand to the whole form is already "one price": shown and saved as such (the server reuses it).
    const single = t.services.length === 1 && t.services[0]?.rowIds == null;
    if (single) return { mode: "FORM", formPrice: t.prices[0]?.price ?? null, rowPrices: {} };
    return { mode: t.services.length > 0 ? "LINKS" : "FORM", formPrice: null, rowPrices: {} };
  }
  const rowPrices: Record<string, number | null> = {};
  for (const p of t.prices) if (p.priceRow) rowPrices[p.priceRow] = p.price ?? null;
  return { mode: t.priceMode, formPrice: t.priceMode === "FORM" ? (t.prices[0]?.price ?? null) : null, rowPrices };
}

/**
 * What to send to the prices endpoint after the form is saved; null = nothing to send (hand-linked services, or a new
 * form nobody priced yet). A form already priced always sends, so a removed price takes its service off sale.
 */
export function pricesRequest(p: Pricing, rows: FormRow[], wasPriced: boolean, version: number): LabPricesRequest | null {
  if (p.mode === "LINKS") return null;
  if (p.mode === "FORM") return p.formPrice == null && !wasPriced ? null : { mode: "FORM", formPrice: p.formPrice, rowPrices: {}, version };
  const ids = new Set(rows.map((r) => r.id));
  const rowPrices: Record<string, number> = {};
  for (const [id, price] of Object.entries(p.rowPrices)) if (price != null && ids.has(id)) rowPrices[id] = price;
  if (Object.keys(rowPrices).length === 0 && !wasPriced) return null;
  return { mode: "ROWS", rowPrices, version };
}

/** Sum of the row prices: what the whole form costs when every test is ordered. */
export function totalOf(p: Pricing, rows: FormRow[]): number {
  return rows.reduce((sum, r) => sum + (p.rowPrices[r.id] ?? 0), 0);
}
