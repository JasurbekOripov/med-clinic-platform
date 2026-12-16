import { describe, expect, it } from "vitest";
import type { LabResult } from "@/api/types";
import { groupBySection } from "./PatientLabResults";

const result = (id: string, visitId: string, sectionName: string | null) => ({ id, visitId, sectionName }) as unknown as LabResult;

describe("lab results printed per section", () => {
  it("puts the tests of one visit and section together, other visits and sections apart", () => {
    const groups = groupBySection([
      result("ca", "v2", "Bioximiya"),
      result("rf", "v2", "Bioximiya"),
      result("sp", "v2", "Spermogramma"),
      result("ast", "v1", "Bioximiya"),
      result("x", "v1", null),
    ]);
    expect(groups.map((g) => [g.sectionName, g.results.map((r) => r.id)])).toEqual([
      ["Bioximiya", ["ca", "rf"]],
      ["Spermogramma", ["sp"]],
      ["Bioximiya", ["ast"]],
      [null, ["x"]],
    ]);
  });
});
