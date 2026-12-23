import { describe, expect, it } from "vitest";
import type { Floor } from "@/api/types";
import { byFloor } from "./InpatientPage";

const floor = (id: string, name: string, sortOrder: number): Floor => ({ id, name, sortOrder, version: 0 });

describe("inpatient floors", () => {
  it("groups rooms floor by floor in the floors' order, rooms on no floor last", () => {
    const floors = [floor("f1", "1-qavat", 1), floor("f2", "2-qavat", 2)];
    const rooms = [
      { name: "201", floorId: "f2" },
      { name: "101", floorId: "f1" },
      { name: "Eski", floorId: null },
      { name: "Gone", floorId: "deleted" },
      { name: "102", floorId: "f1" },
    ];
    const groups = byFloor(floors, rooms, (r) => r.floorId);
    expect(groups.map((g) => [g.floor?.name ?? null, g.items.map((r) => r.name)])).toEqual([
      ["1-qavat", ["101", "102"]],
      ["2-qavat", ["201"]],
      [null, ["Eski", "Gone"]],
    ]);
  });

  it("keeps an empty floor (the Admin adds rooms to it) and adds no 'no floor' group when every room has one", () => {
    const groups = byFloor([floor("f1", "1-qavat", 1)], [] as { floorId: string }[], (r) => r.floorId);
    expect(groups).toEqual([{ floor: floor("f1", "1-qavat", 1), items: [] }]);
  });
});
