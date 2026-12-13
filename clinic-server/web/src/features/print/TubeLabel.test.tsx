import { render } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import type { SampleLabel } from "@/api/types";
import { barcodeText, shortName, TubeLabel } from "./TubeLabel";

const label: SampleLabel = {
  sampleNo: 100001, lastName: "Karimova", firstName: "dilnoza", cardNo: 12, sectionName: "Biokimyo", tubeName: "Zardob",
  color: "GOLD", services: ["ALT", "AST"], collectedAt: "2026-12-13T05:10:00Z", resultIds: ["r1"],
};

describe("tube label", () => {
  it("writes the surname and the first letter of the name", () => {
    expect(shortName("Karimova", "dilnoza")).toBe("Karimova D.");
    expect(shortName(" Oʻrinov ", "Gʻayrat")).toBe("Oʻrinov G.");
    expect(shortName("Karimova", "")).toBe("Karimova");
    expect(shortName(null, null)).toBe("—");
  });

  it("encodes at least six digits", () => {
    expect(barcodeText(42)).toBe("000042");
    expect(barcodeText(1234567)).toBe("1234567");
  });

  it("draws the barcode with its number, the section and the tube", () => {
    const { container, getByText } = render(<TubeLabel label={label} />);
    expect(getByText("Karimova D.")).toBeTruthy();
    expect(getByText("100001")).toBeTruthy();
    expect(getByText("Biokimyo · Zardob")).toBeTruthy();
    // Taken at 05:10 UTC = 10:10 in Tashkent, whatever the PC's time zone.
    expect(container.textContent).toContain("10:10");
    expect(container.textContent).not.toContain("T05:10");
    expect(container.querySelectorAll("svg rect").length).toBeGreaterThan(10);
  });
});
