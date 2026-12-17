import { describe, expect, it } from "vitest";
import { departmentOf, departmentsList, placementOf } from "./departments";

const t = (k: string) => k;
const physio = { id: "d1", name: "Fizioterapiya", sortOrder: 0, version: 0 };

describe("price list departments", () => {
  it("names a group's department", () => {
    expect(departmentOf({ area: "LAB", departmentId: undefined })).toBe("LAB");
    expect(departmentOf({ area: "DEPARTMENT", departmentId: "d1" })).toBe("d1");
    expect(departmentOf({ area: undefined, departmentId: undefined })).toBe("OTHER");
  });

  it("lists consultations, the lab, the admin's departments, and other services only when needed", () => {
    expect(departmentsList([physio], [{ area: "LAB", departmentId: undefined }], t).map((d) => d.key)).toEqual(["CONSULTATION", "LAB", "d1"]);
    expect(departmentsList([], [{ area: undefined, departmentId: undefined }], t).map((d) => d.key)).toEqual(["CONSULTATION", "LAB", "OTHER"]);
  });

  it("turns a key into what the server expects", () => {
    expect(placementOf("LAB")).toEqual({ area: "LAB", noDepartment: false });
    expect(placementOf("d1")).toEqual({ area: "DEPARTMENT", departmentId: "d1", noDepartment: false });
    expect(placementOf("OTHER")).toEqual({ noDepartment: true });
  });
});
