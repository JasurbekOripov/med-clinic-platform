import { render } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import type { SampleLabel } from "@/api/types";
import { barcodeText, labelKey, patientName, staffInitials, TubeLabel } from "./TubeLabel";

const label: SampleLabel = {
  sampleNo: 100001, lastName: "Karimova", firstName: "dilnoza", cardNo: 12, sectionName: "Biokimyo", tubeName: "Zardob",
  color: "GOLD", services: ["ALT", "AST"], collectedAt: "2026-12-13T05:10:00Z", collectedByName: "Amonov Alisher Karimovich",
  resultIds: ["r1"],
};

describe("tube label", () => {
  it("writes the first name in full, then the surname", () => {
    expect(patientName("Karimova", "dilnoza")).toBe("Dilnoza Karimova");
    expect(patientName(" Oʻrinov ", " gʻayrat ")).toBe("Gʻayrat Oʻrinov");
    expect(patientName("Karimova", "")).toBe("Karimova");
    expect(patientName(null, null)).toBe("—");
  });

  it("writes who took the sample as surname and initials", () => {
    expect(staffInitials("Amonov Alisher Karimovich")).toBe("Amonov A. K.");
    expect(staffInitials("  Amonov   alisher ")).toBe("Amonov A.");
    expect(staffInitials("Amonov")).toBe("Amonov");
    expect(staffInitials(null)).toBe("");
    expect(staffInitials("  ")).toBe("");
  });

  it("encodes at least six digits", () => {
    expect(barcodeText(42)).toBe("000042");
    expect(barcodeText(1234567)).toBe("1234567");
  });

  it("keys the labels of one tube apart by section", () => {
    expect(labelKey(label)).not.toBe(labelKey({ ...label, sectionName: "IFA" }));
    expect(labelKey({ ...label, sectionName: null })).toBe("100001:");
  });

  it("draws the barcode with its number, the section, the tube, who took it and the card", () => {
    const { container, getByText } = render(<TubeLabel label={label} />);
    expect(getByText("Dilnoza Karimova")).toBeTruthy();
    expect(getByText("100001")).toBeTruthy();
    expect(getByText("Biokimyo").tagName).toBe("SPAN");
    expect(container.textContent).toContain("Biokimyo · Zardob");
    expect(getByText("Amonov A. K.")).toBeTruthy();
    // Taken at 05:10 UTC = 10:10 in Tashkent, whatever the PC's time zone.
    expect(container.textContent).toContain("10:10");
    expect(container.textContent).not.toContain("T05:10");
    expect(container.querySelectorAll("svg rect").length).toBeGreaterThan(10);
  });

  it("prints a label without section, tube or collector", () => {
    const { container } = render(<TubeLabel label={{ ...label, sectionName: null, tubeName: null, collectedByName: null, collectedAt: null }} />);
    expect(container.textContent).not.toContain("·");
    expect(container.textContent).toContain("100001");
  });
});
