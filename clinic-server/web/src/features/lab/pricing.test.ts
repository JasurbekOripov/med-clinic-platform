import { describe, expect, it } from "vitest";
import type { FormRow } from "@/api/types";
import { hasPrice, pricesRequest, pricingOf, totalOf } from "./pricing";

const row = (id: string) => ({ id, name: id, kind: "NUMBER" }) as unknown as FormRow;

describe("lab form pricing: one price for the form, or a price per test (the lab chooses)", () => {
  it("reads the price of a form sold as a whole", () => {
    const p = pricingOf({
      priceMode: "FORM",
      services: [{ serviceId: "s" }],
      prices: [{ serviceId: "s", rowIds: null, priceRow: null, name: "Umumiy siydik", price: 30000, active: true }],
    });
    expect(p).toEqual({ mode: "FORM", formPrice: 30000, rowPrices: {} });
    expect(pricingOf(undefined)).toEqual({ mode: "FORM", formPrice: null, rowPrices: {} });
  });

  it("shows one service linked to the whole form as the form's one price", () => {
    const p = pricingOf({
      priceMode: null,
      services: [{ serviceId: "s" }],
      prices: [{ serviceId: "s", rowIds: null, priceRow: null, name: "Prolaktin", price: 70000, active: true }],
    });
    expect(p).toEqual({ mode: "FORM", formPrice: 70000, rowPrices: {} });
  });

  it("reads the price of each test of a form priced per test", () => {
    const p = pricingOf({
      priceMode: "ROWS",
      services: [{ serviceId: "s1", rowIds: ["a"], priceRow: "a" }],
      prices: [{ serviceId: "s1", rowIds: ["a"], priceRow: "a", name: "Albumin", price: 25000, active: true }],
    });
    expect(p).toEqual({ mode: "ROWS", formPrice: null, rowPrices: { a: 25000 } });
    expect(pricingOf({ priceMode: null, services: [{ serviceId: "s1" }, { serviceId: "s2" }], prices: [] }).formPrice).toBeNull();
  });

  it("sends one price, or the priced rows still on the form; nothing when nothing was entered", () => {
    expect(pricesRequest({ mode: "FORM", formPrice: null, rowPrices: {} }, [], false, 0)).toBeNull();
    expect(pricesRequest({ mode: "FORM", formPrice: 9000, rowPrices: {} }, [], false, 3)).toEqual({ mode: "FORM", formPrice: 9000, rowPrices: {}, version: 3 });
    const rows = [row("a"), row("b")];
    expect(pricesRequest({ mode: "ROWS", formPrice: null, rowPrices: { a: 25000, b: null, gone: 1 } }, rows, false, 2))
      .toEqual({ mode: "ROWS", rowPrices: { a: 25000 }, version: 2 });
    expect(pricesRequest({ mode: "ROWS", formPrice: null, rowPrices: {} }, rows, false, 2)).toBeNull();
    // Priced per test before: clearing every price is sent, so those tests go off sale.
    expect(pricesRequest({ mode: "ROWS", formPrice: null, rowPrices: {} }, rows, true, 2)).toEqual({ mode: "ROWS", rowPrices: {}, version: 2 });
  });

  it("totals the tests and knows when a real price was typed", () => {
    const p = { mode: "ROWS" as const, formPrice: null, rowPrices: { a: 25000, b: 30000 } };
    expect(totalOf(p, [row("a"), row("b")])).toBe(55000);
    expect(hasPrice(p)).toBe(true);
    expect(hasPrice({ mode: "ROWS", formPrice: null, rowPrices: { a: 0 } })).toBe(false);
    expect(hasPrice({ mode: "FORM", formPrice: 1, rowPrices: {} })).toBe(true);
  });
});
