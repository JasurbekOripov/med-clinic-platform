import { describe, expect, it } from "vitest";
import type { FormRow } from "@/api/types";
import { matchByName, normName, pruneLinks } from "./serviceLinks";

const row = (id: string, name: string, kind: FormRow["kind"] = "NUMBER"): FormRow => ({
  id, kind, name, unit: null, decimals: 0, options: [], normalPositive: false, ranges: [], columnNorms: {},
});

describe("service links", () => {
  it("compares names loosely, Cyrillic look-alikes included", () => {
    expect(normName(" АЛТ ")).toBe(normName("alt"));
    expect(normName("Glyukoza (qon)")).toBe("glyukozaqon");
  });

  it("links rows to same-named free services, skipping headings and services of other forms", () => {
    const rows = [row("h", "Jigar", "HEADER"), row("1", "ALT"), row("2", "AST"), row("3", "Glyukoza")];
    const services = [{ id: "a", name: "ALT" }, { id: "b", name: "AST" }, { id: "g", name: "Glyukoza" }, { id: "j", name: "Jigar" }];
    const { links, added } = matchByName(rows, services, new Map([["a", null]]), (id) => id === "b");
    expect(added).toBe(1);
    expect([...links]).toEqual([["a", null], ["g", ["3"]]]);
  });

  it("drops removed rows from links and keeps the same map when nothing changed", () => {
    const rows = [row("1", "ALT")];
    const same = new Map([["a", ["1"]], ["p", null]]);
    expect(pruneLinks(same, rows)).toBe(same);
    expect([...pruneLinks(new Map([["a", ["1", "2"]], ["b", ["2"]]]), rows)]).toEqual([["a", ["1"]], ["b", []]]);
  });
});
