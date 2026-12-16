import { describe, expect, it } from "vitest";
import type { FormRow } from "@/api/types";
import { pricesRequest, pricingOf } from "./pricing";

const row = (id: string): FormRow => ({ id, kind: "TEXT", name: id, decimals: 0, options: [], normalPositive: false, ranges: [], columnNorms: {} });

describe("lab form pricing", () => {
  it("reads the prices of a priced form", () => {
    const p = pricingOf({
      priceMode: "ROWS",
      services: [],
      prices: [{ serviceId: "s1", rowIds: ["a"], priceRow: "a", name: "A", price: 5000, active: true }],
    });
    expect(p).toEqual({ mode: "ROWS", formPrice: null, rowPrices: { a: 5000 } });
    expect(pricingOf({ priceMode: null, services: [{ serviceId: "s", rowIds: ["a"] }], prices: [] }).mode).toBe("LINKS");
    expect(pricingOf({ priceMode: null, services: [{ serviceId: "s1" }, { serviceId: "s2" }], prices: [] }).mode).toBe("LINKS");
    expect(pricingOf(undefined).mode).toBe("FORM");
  });

  it("shows one service linked to the whole form as the form's one price", () => {
    const p = pricingOf({
      priceMode: null,
      services: [{ serviceId: "s" }],
      prices: [{ serviceId: "s", rowIds: null, priceRow: null, name: "Prolaktin", price: 70000, active: true }],
    });
    expect(p).toEqual({ mode: "FORM", formPrice: 70000, rowPrices: {} });
  });

  it("sends nothing for an unpriced new form, everything for a priced one", () => {
    expect(pricesRequest({ mode: "FORM", formPrice: null, rowPrices: {} }, [], false, 0)).toBeNull();
    expect(pricesRequest({ mode: "FORM", formPrice: 9000, rowPrices: {} }, [], false, 3)).toEqual({ mode: "FORM", formPrice: 9000, rowPrices: {}, version: 3 });
    expect(pricesRequest({ mode: "LINKS", formPrice: 1, rowPrices: {} }, [], true, 0)).toBeNull();
  });

  it("drops empty prices and rows that were deleted", () => {
    const req = pricesRequest({ mode: "ROWS", formPrice: null, rowPrices: { a: 100, b: null, gone: 5 } }, [row("a"), row("b")], true, 1);
    expect(req).toEqual({ mode: "ROWS", rowPrices: { a: 100 }, version: 1 });
    expect(pricesRequest({ mode: "ROWS", formPrice: null, rowPrices: {} }, [row("a")], false, 1)).toBeNull();
    expect(pricesRequest({ mode: "ROWS", formPrice: null, rowPrices: {} }, [row("a")], true, 1)).toEqual({ mode: "ROWS", rowPrices: {}, version: 1 });
  });
});
