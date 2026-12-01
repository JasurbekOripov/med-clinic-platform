import { describe, expect, it } from "vitest";
import { preset } from "./period";

describe("report period presets", () => {
  it("are calendar days around today (Monday weeks)", () => {
    const today = "2026-11-30"; // a Monday
    expect(preset("today", today)).toEqual({ from: "2026-11-30", to: "2026-11-30" });
    expect(preset("yesterday", today)).toEqual({ from: "2026-11-29", to: "2026-11-29" });
    expect(preset("week", today)).toEqual({ from: "2026-11-30", to: "2026-11-30" });
    expect(preset("week", "2026-12-06")).toEqual({ from: "2026-11-30", to: "2026-12-06" });
    expect(preset("month", today)).toEqual({ from: "2026-11-01", to: "2026-11-30" });
    expect(preset("lastMonth", "2026-01-15")).toEqual({ from: "2025-12-01", to: "2025-12-31" });
  });
});
