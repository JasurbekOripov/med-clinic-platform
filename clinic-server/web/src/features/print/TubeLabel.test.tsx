import { render } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import type { SampleLabel } from "@/api/types";
import {
  barcodeText,
  firstNameOf,
  labelKey,
  labelPaper,
  OrientedTubeLabel,
  saveLabelOrientation,
  savedLabelOrientation,
  shortFullName,
  TubeLabel,
} from "./TubeLabel";

const label: SampleLabel = {
  sampleNo: 100001, lastName: "Karimova", firstName: "dilnoza", fullName: "Karimova Dilnoza Aliyevna", cardNo: 12, sectionName: "Biokimyo", tubeName: "Zardob",
  color: "GOLD", services: ["ALT", "AST"], collectedAt: "2026-12-13T05:10:00Z",
  resultIds: ["r1"],
};

describe("tube label", () => {
  it("writes the first name in full, large", () => {
    expect(firstNameOf("dilnoza")).toBe("Dilnoza");
    expect(firstNameOf(" gʻayrat ")).toBe("Gʻayrat");
    expect(firstNameOf("")).toBe("—");
    expect(firstNameOf(null)).toBe("—");
  });

  it("writes the patient as surname and initials", () => {
    expect(shortFullName("Amonov Alisher Karimovich")).toBe("Amonov A. K.");
    expect(shortFullName("  Oʻrinov   gʻayrat ")).toBe("Oʻrinov G.");
    expect(shortFullName("Amonov")).toBe("Amonov");
    expect(shortFullName(null, "Karimova")).toBe("Karimova");
    expect(shortFullName("  ", null)).toBe("");
  });

  it("encodes at least six digits", () => {
    expect(barcodeText(42)).toBe("000042");
    expect(barcodeText(1234567)).toBe("1234567");
  });

  it("keys the labels of one tube apart by section", () => {
    expect(labelKey(label)).not.toBe(labelKey({ ...label, sectionName: "IFA" }));
    expect(labelKey({ ...label, sectionName: null })).toBe("100001:");
  });

  it("draws the name, the barcode with its number, the section, the tube and the card", () => {
    const { container, getByText } = render(<TubeLabel label={label} />);
    expect(getByText("Dilnoza")).toBeTruthy();
    expect(getByText("100001")).toBeTruthy();
    expect(getByText("Biokimyo").tagName).toBe("SPAN");
    expect(container.textContent).toContain("Biokimyo · Zardob");
    expect(getByText("Karimova D. A.")).toBeTruthy();
    // Taken at 05:10 UTC = 10:10 in Tashkent, whatever the PC's time zone.
    expect(container.textContent).toContain("10:10");
    expect(container.textContent).not.toContain("T05:10");
    expect(container.querySelectorAll("svg rect").length).toBeGreaterThan(10);
  });

  it("prints a label without section or tube", () => {
    const { container } = render(<TubeLabel label={{ ...label, sectionName: null, tubeName: null, collectedAt: null }} />);
    expect(container.textContent).not.toContain("·");
    expect(container.textContent).toContain("100001");
  });

  it("prints on landscape paper by default, or turned onto portrait paper, and each computer remembers the choice", () => {
    window.localStorage.clear();
    expect(savedLabelOrientation()).toBe("landscape");
    expect(labelPaper("landscape")).toBe("label");
    saveLabelOrientation("portrait");
    expect(savedLabelOrientation()).toBe("portrait");
    expect(labelPaper("portrait")).toBe("labelPortrait");
    const { container } = render(<OrientedTubeLabel label={label} orientation="portrait" />);
    const page = container.querySelector<HTMLElement>("[data-orientation=portrait]")!;
    expect(page.className).toContain("w-[25mm]");
    expect((page.firstElementChild as HTMLElement).style.transform).toBe("translateX(25mm) rotate(90deg)");
    expect(container.querySelector(".tube-label")).toBeTruthy();
    window.localStorage.clear();
  });
});
