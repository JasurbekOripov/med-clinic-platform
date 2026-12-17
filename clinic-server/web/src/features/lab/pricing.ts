import type { LabPricesRequest, LabTemplate } from "@/api/types";

/**
 * A form's price in the editor: one price for the whole form (owner's decision, 2026-12-16: "one lab test, one full
 * price, no separate price for fields"). A form priced per row, or linked by hand to several services, before that
 * shows no price until the lab enters one; saving it then sells the form as one test.
 */
export type Pricing = { formPrice: number | null };

export function pricingOf(t?: Pick<LabTemplate, "priceMode" | "prices" | "services">): Pricing {
  if (!t) return { formPrice: null };
  // Already one price: a form priced as a whole, or one service linked by hand to the whole form (the server reuses it).
  const whole = t.priceMode === "FORM" || (t.priceMode == null && t.services.length === 1 && t.services[0]?.rowIds == null);
  return { formPrice: whole ? (t.prices[0]?.price ?? null) : null };
}

/** What to send to the prices endpoint after the form is saved; null = no price entered, nothing to send. */
export function pricesRequest(p: Pricing, version: number): LabPricesRequest | null {
  return p.formPrice == null ? null : { mode: "FORM", formPrice: p.formPrice, rowPrices: {}, version };
}
