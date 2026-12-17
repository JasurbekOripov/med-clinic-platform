import { describe, expect, it } from "vitest";
import { filtersOn, NO_FILTERS, preset, searchOf } from "./visitFilters";

describe("patients page visit filters", () => {
  it("lists patients until a filter is set", () => {
    expect(filtersOn(NO_FILTERS)).toBe(false);
    expect(filtersOn({ ...NO_FILTERS, payment: "UNPAID" })).toBe(true);
    expect(filtersOn({ ...NO_FILTERS, minAmount: 0 })).toBe(true);
    expect(filtersOn({ ...NO_FILTERS, sort: "AMOUNT_DESC" })).toBe(true);
  });

  it("sends only the filters that are set", () => {
    expect(searchOf(NO_FILTERS, "", 0)).toEqual({
      q: undefined, from: undefined, to: undefined, payment: undefined, minAmount: undefined, maxAmount: undefined, sort: "NEWEST", page: 0,
    });
    expect(searchOf({ ...NO_FILTERS, from: "2026-12-01", payment: "PAID", maxAmount: 100000 }, "Karimov", 2)).toMatchObject({
      q: "Karimov", from: "2026-12-01", payment: "PAID", maxAmount: 100000, page: 2,
    });
  });

  it("builds the quick date ranges in calendar days", () => {
    expect(preset("today", "2026-12-16")).toEqual({ from: "2026-12-16", to: "2026-12-16" });
    expect(preset("week", "2026-12-03")).toEqual({ from: "2026-11-27", to: "2026-12-03" });
    expect(preset("month", "2026-12-16")).toEqual({ from: "2026-12-01", to: "2026-12-16" });
  });
});
