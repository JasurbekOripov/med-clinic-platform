import { describe, expect, it } from "vitest";
import { pricesRequest, pricingOf } from "./pricing";

describe("lab form pricing: one price per form", () => {
  it("reads the price of a form sold as a whole", () => {
    const p = pricingOf({
      priceMode: "FORM",
      services: [{ serviceId: "s" }],
      prices: [{ serviceId: "s", rowIds: null, priceRow: null, name: "Umumiy siydik", price: 30000, active: true }],
    });
    expect(p).toEqual({ formPrice: 30000 });
    expect(pricingOf(undefined)).toEqual({ formPrice: null });
  });

  it("shows one service linked to the whole form as the form's one price", () => {
    const p = pricingOf({
      priceMode: null,
      services: [{ serviceId: "s" }],
      prices: [{ serviceId: "s", rowIds: null, priceRow: null, name: "Prolaktin", price: 70000, active: true }],
    });
    expect(p).toEqual({ formPrice: 70000 });
  });

  it("shows no price for a form priced per row or linked to several services, until the lab enters one", () => {
    const rows = pricingOf({
      priceMode: "ROWS",
      services: [{ serviceId: "s1", rowIds: ["a"], priceRow: "a" }],
      prices: [{ serviceId: "s1", rowIds: ["a"], priceRow: "a", name: "ALT", price: 5000, active: true }],
    });
    expect(rows).toEqual({ formPrice: null });
    expect(pricingOf({ priceMode: null, services: [{ serviceId: "s1" }, { serviceId: "s2" }], prices: [] })).toEqual({ formPrice: null });
  });

  it("sends one price for the whole form, nothing when none was entered", () => {
    expect(pricesRequest({ formPrice: null }, 0)).toBeNull();
    expect(pricesRequest({ formPrice: 9000 }, 3)).toEqual({ mode: "FORM", formPrice: 9000, rowPrices: {}, version: 3 });
    expect(pricesRequest({ formPrice: 0 }, 1)).toEqual({ mode: "FORM", formPrice: 0, rowPrices: {}, version: 1 });
  });
});
