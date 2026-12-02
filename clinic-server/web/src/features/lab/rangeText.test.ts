import { describe, expect, it } from "vitest";
import { decimalsOf, formatRangeText, parsePastedRows, parseRangeText, sexFromLabel } from "./rangeText";
import { formatValue } from "./flags";

/** Arbitrary sample values in the lab's own format, not medical advice. */
describe("norm text", () => {
  it("reads what the lab types", () => {
    expect(parseRangeText("130 - 160")).toEqual({ low: 130, high: 160, text: null });
    expect(parseRangeText("0,85 – 1,05")).toEqual({ low: 0.85, high: 1.05, text: null });
    expect(parseRangeText("≤ 5")).toEqual({ low: null, high: 5, text: null });
    expect(parseRangeText(">10")).toEqual({ low: 10, high: null, text: null });
    expect(parseRangeText("-")).toEqual({ low: null, high: null, text: null });
    expect(parseRangeText("manfiy")).toEqual({ low: null, high: null, text: "manfiy" });
    expect(formatRangeText(parseRangeText("4 - 9"))).toBe("4 - 9");
    expect(formatRangeText(parseRangeText("4,0 - 5,5"))).toBe("4 - 5,5");
    expect(decimalsOf([{ low: 0.108, high: 0.282 }, { low: 1, high: null }])).toBe(3);
    expect(decimalsOf([])).toBe(0);
    expect(formatRangeText({ low: null, high: 5, text: null })).toBe("≤ 5");
  });

  it("knows whom a norm is for", () => {
    expect(sexFromLabel("Erkak.")).toBe("MALE");
    expect(sexFromLabel("Ayol")).toBe("FEMALE");
    expect(sexFromLabel("женщины")).toBe("FEMALE");
    expect(sexFromLabel("-")).toBe("ANY");
  });

  it("never rounds away typed digits", () => {
    expect(formatValue(9.45, 1)).toBe("9,45");
    expect(formatValue(88, 1)).toBe("88,0");
    expect(formatValue(307, 0)).toBe("307");
  });
});

describe("rows pasted from Excel", () => {
  it("makes headings, rows, units and norms; repeats of a name add another norm", () => {
    const rows = parsePastedRows(
      ["Qon tahlili", "Gemoglobin (HGB)\tg/l\tErkak.\t130 - 160", "Gemoglobin (HGB)\tg/l\tAyol\t120 - 140", "Bazofil (BAS#)\t10^9/L\t-\t-", "ECHT;mm/soat;2 - 10", ""].join("\n"),
    );
    expect(rows.map((r) => [r.kind, r.name, r.unit])).toEqual([
      ["HEADER", "Qon tahlili", null],
      ["NUMBER", "Gemoglobin (HGB)", "g/l"],
      ["NUMBER", "Bazofil (BAS#)", "10^9/L"],
      ["NUMBER", "ECHT", "mm/soat"],
    ]);
    expect(rows[1]!.ranges.map((r) => [r.sex, r.low, r.high])).toEqual([["MALE", 130, 160], ["FEMALE", 120, 140]]);
    expect(rows[2]!.ranges).toEqual([]);
    expect(rows[3]!.ranges[0]).toMatchObject({ sex: "ANY", low: 2, high: 10 });
  });
});
