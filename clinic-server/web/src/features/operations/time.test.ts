import { describe, expect, it } from "vitest";
import { addDays, dayOf, endOf, timeOf, toInstant } from "./time";

describe("operation times are Tashkent wall time", () => {
  it("round-trips a local date and time", () => {
    const at = toInstant("2026-12-08", "09:30");
    expect(at).toBe("2026-12-08T04:30:00.000Z");
    expect(dayOf(at)).toBe("2026-12-08");
    expect(timeOf(at)).toBe("09:30");
  });

  it("handles late evening (next UTC day is still the same Tashkent day) and day arithmetic", () => {
    expect(dayOf("2026-12-08T18:59:00Z")).toBe("2026-12-08");
    expect(dayOf("2026-12-08T19:00:00Z")).toBe("2026-12-09");
    expect(timeOf(endOf(toInstant("2026-12-08", "23:30"), 60))).toBe("00:30");
    expect(addDays("2026-12-31", 1)).toBe("2027-01-01");
    expect(addDays("2026-03-01", -1)).toBe("2026-02-28");
  });
});
