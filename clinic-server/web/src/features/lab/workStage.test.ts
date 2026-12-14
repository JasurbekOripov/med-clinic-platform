import { describe, expect, it } from "vitest";
import { matchesStage, workStage } from "./workStage";

const at = "2026-12-12T08:00:00Z";

describe("workStage", () => {
  it("a waiting test without a sample is new", () => {
    expect(workStage({ status: "WAITING", collectedAt: undefined })).toBe("NEW");
  });

  it("a waiting test whose sample was taken is collected", () => {
    expect(workStage({ status: "WAITING", collectedAt: at })).toBe("COLLECTED");
  });

  it("values being entered count as collected even without a recorded sample", () => {
    expect(workStage({ status: "DRAFT", collectedAt: undefined })).toBe("COLLECTED");
  });

  it("a ready result is ready", () => {
    expect(workStage({ status: "READY", collectedAt: at })).toBe("READY");
  });

  it("a cancelled test is cancelled, whatever its sample", () => {
    expect(workStage({ status: "CANCELLED", collectedAt: at })).toBe("CANCELLED");
  });
});

describe("matchesStage", () => {
  it("ALL matches every stage, the others only their own", () => {
    const fresh = { status: "WAITING" as const, collectedAt: undefined };
    expect(matchesStage(fresh, "ALL")).toBe(true);
    expect(matchesStage(fresh, "NEW")).toBe(true);
    expect(matchesStage(fresh, "COLLECTED")).toBe(false);
    expect(matchesStage(fresh, "READY")).toBe(false);
  });
});
