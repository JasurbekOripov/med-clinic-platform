import JsBarcode from "jsbarcode";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import type { SampleLabel } from "@/api/types";

/** "Dilnoza": the first name in full, large, as the owner's lab prints it on a tube (2026-12-13). */
export function firstNameOf(firstName?: string | null): string {
  const first = firstName?.trim();
  return first ? first.charAt(0).toLocaleUpperCase("uz") + first.slice(1) : "—";
}

/** "Karimova D. A.": the patient's surname and initials, the second name line of the owner's labels. */
export function shortFullName(fullName?: string | null, lastName?: string | null): string {
  const [surname, ...rest] = fullName?.trim().split(/\s+/).filter(Boolean) ?? [];
  if (!surname) return lastName?.trim() ?? "";
  return [surname, ...rest.map((w) => `${w.charAt(0).toLocaleUpperCase("uz")}.`)].join(" ");
}

/** React key of a label: a tube that serves several sections prints one label per section with the same number. */
export const labelKey = (l: Pick<SampleLabel, "sampleNo" | "sectionName">) => `${l.sampleNo}:${l.sectionName ?? ""}`;

/** The number as encoded: at least 6 digits (an even count keeps Code 128 short on a narrow label). */
export const barcodeText = (no: number) => String(no).padStart(6, "0");

/**
 * One 40 x 25 mm tube label: the first name in full, Code 128 barcode with the tube's number, section (bold: labels of
 * one tube differ only by it), tube, date, the patient as "Karimova D. A." and the card number. Black on white only,
 * sized in millimetres so a thermal printer prints it as previewed.
 */
export function TubeLabel({ label }: { label: SampleLabel }) {
  const { t } = useTranslation();
  const svg = React.useRef<SVGSVGElement>(null);
  const text = barcodeText(label.sampleNo);
  React.useLayoutEffect(() => {
    if (!svg.current) return;
    JsBarcode(svg.current, text, { format: "CODE128", displayValue: false, margin: 0, height: 40, width: 2 });
    // 26 mm wide, centred: on a 40 mm label that leaves the blank margin (quiet zone, about ten bar widths) that
    // scanners need on both sides; the bars stay proportional whatever the number's length.
    svg.current.setAttribute("preserveAspectRatio", "none");
    svg.current.style.width = "26mm";
    svg.current.style.height = "9mm";
  }, [text]);
  return (
    <div className="tube-label flex h-[25mm] w-[40mm] flex-col overflow-hidden bg-white px-[1.5mm] py-[1mm] font-sans leading-tight text-black">
      <div className="truncate text-[9pt] font-bold">{firstNameOf(label.firstName)}</div>
      <svg ref={svg} role="img" aria-label={text} className="mx-auto mt-[0.5mm] block" />
      <div className="text-center font-mono text-[7pt] tracking-wider">{text}</div>
      <div className="flex justify-between gap-1 text-[6pt]">
        <span className="truncate">
          {label.sectionName && <span className="font-bold">{label.sectionName}</span>}
          {label.sectionName && label.tubeName && " · "}
          {label.tubeName}
        </span>
        {label.collectedAt && <span className="shrink-0">{formatDateTime(label.collectedAt)}</span>}
      </div>
      <div className="flex justify-between gap-1 text-[6pt]">
        <span className="truncate font-semibold">{shortFullName(label.fullName, label.lastName)}</span>
        {label.cardNo != null && <span className="shrink-0">{t("patients.card")} {label.cardNo}</span>}
      </div>
    </div>
  );
}

/** Labels one per page, for `printDocument("label")`. */
export function TubeLabels({ labels }: { labels: SampleLabel[] }) {
  return (
    <>
      {labels.map((l) => (
        <div key={labelKey(l)} className="print-page">
          <TubeLabel label={l} />
        </div>
      ))}
    </>
  );
}
