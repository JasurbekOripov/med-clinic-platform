import { describe, expect, it } from "vitest";
import type { FormRow } from "@/api/types";
import { withDefaults } from "./defaults";

const row = (over: Partial<FormRow>): FormRow => ({ id: "r1", kind: "TEXT", name: "Leykotsitlar", decimals: 1, options: [], normalPositive: false, ranges: [], columnNorms: {}, ...over }) as FormRow;

describe("withDefaults", () => {
  it("fills an empty single-value text row", () => {
    expect(withDefaults([row({ defaultText: "abs" })], [], {})).toEqual({ r1: { text: "abs" } });
  });

  it("fills only the empty cells of a multi-column row", () => {
    const columns = [{ id: "u" }, { id: "c" }, { id: "v" }];
    const out = withDefaults([row({ defaultText: "abs" })], columns, { r1: { cells: { c: "3-4" } } });
    expect(out.r1).toEqual({ cells: { u: "abs", c: "3-4", v: "abs" } });
  });

  it("never replaces a value and ignores rows without a default or of another kind", () => {
    const rows = [row({ defaultText: "abs" }), row({ id: "r2" }), row({ id: "r3", kind: "NUMBER", defaultText: "abs" }), row({ id: "r4", defaultText: "  " })];
    expect(withDefaults(rows, [], { r1: { text: "bor" } })).toEqual({ r1: { text: "bor" } });
  });

  it("fills abs where the norm is abs and the row has no default of its own", () => {
    expect(withDefaults([row({ normalText: "abs" }), row({ id: "r2", normalText: "1-2" })], [], {})).toEqual({ r1: { text: "abs" } });
    const columns = [{ id: "u" }, { id: "c" }];
    const out = withDefaults([row({ columnNorms: { u: "abs", c: "2-4" } })], columns, {});
    expect(out.r1).toEqual({ cells: { u: "abs" } });
    expect(withDefaults([row({ normalText: "abs", defaultText: "yoʻq" })], [], {})).toEqual({ r1: { text: "yoʻq" } });
  });
});
