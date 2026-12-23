import { describe, expect, it } from "vitest";
import { discountOf, priceFor, priceLabel } from "./pricing";

const consultation = { price: 150000, perDoctor: true, doctorPrices: [{ staffId: "d1", price: 200000 }] };

describe("visit pricing preview", () => {
  it("uses the doctor's own price only for per-doctor services", () => {
    expect(priceFor(consultation, "d1")).toBe(200000);
    expect(priceFor(consultation, "d2")).toBe(150000);
    expect(priceFor(consultation, undefined)).toBe(150000);
    expect(priceFor({ ...consultation, perDoctor: false }, "d1")).toBe(150000);
  });

  it("labels a consultation with the range of its ticked doctors' own prices, there is no general price", () => {
    const f = (n: number) => String(n);
    const two = { price: 0, perDoctor: true, doctorPrices: [{ staffId: "d1", price: 200000 }, { staffId: "d2", price: 150000 }] };
    expect(priceLabel({ ...two, doctorIds: ["d1", "d2"] }, f)).toBe("150000 – 200000");
    expect(priceLabel({ ...two, doctorIds: ["d1"] }, f)).toBe("200000");
    expect(priceLabel({ ...two, doctorIds: [] }, f)).toBe("—");
    expect(priceLabel({ price: 50000, perDoctor: false, doctorPrices: [], doctorIds: [] }, f)).toBe("50000");
  });

  it("rounds the discount half up to whole sum like the server", () => {
    expect(discountOf(150000, 20)).toBe(30000);
    expect(discountOf(12345, 20)).toBe(2469);
    expect(discountOf(12345, 10)).toBe(1235);
    expect(discountOf(12344, 10)).toBe(1234);
    expect(discountOf(5000, undefined)).toBe(0);
  });
});
