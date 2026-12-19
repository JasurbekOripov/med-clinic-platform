import { describe, expect, it } from "vitest";
import type { Patient, VisitListItem } from "@/api/types";
import { groupByPatient } from "./patientGroups";

const person = (id: string) => ({ id, fullName: id, cardNo: 1, phone: "+998901234567" });
const visit = (id: string, patientId: string, createdAt: string) => ({ id, visitNo: 1, patient: person(patientId), createdAt, services: [], total: 0, paid: 0, unpaid: 0 }) as VisitListItem;
const card = (id: string, createdAt: string) => ({ ...person(id), createdAt }) as unknown as Patient;

describe("patients with their visits", () => {
  it("lists each patient once with their visits, and registrations without a visit, newest first", () => {
    const groups = groupByPatient(
      [visit("v3", "ali", "2026-12-19T09:00:00Z"), visit("v2", "vali", "2026-12-19T08:00:00Z"), visit("v1", "ali", "2026-12-19T07:00:00Z")],
      [card("vali", "2026-12-19T07:30:00Z"), card("new", "2026-12-19T10:00:00Z")],
      "NEWEST",
    );
    expect(groups.map((g) => [g.key, g.visits.map((v) => v.id), g.card != null])).toEqual([
      ["new", [], true],
      ["ali", ["v3", "v1"], false],
      ["vali", ["v2"], true],
    ]);
  });
});
