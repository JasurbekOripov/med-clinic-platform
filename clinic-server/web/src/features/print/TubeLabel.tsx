import JsBarcode from "jsbarcode";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import type { SampleLabel } from "@/api/types";

/** "Dilnoza Karimova": the first name in full, then the surname, as the owner's lab prints it on a tube (2026-12-13). */
export function patientName(lastName?: string | null, firstName?: string | null): string {
  const first = firstName?.trim();
  const name = first ? first.charAt(0).toLocaleUpperCase("uz") + first.slice(1) : "";
  return [name, lastName?.trim()].filter(Boolean).join(" ") || "—";
}

/** "Amonov A. K.": a staff member's surname and initials, for who took the sample. */
export function staffInitials(fullName?: string | null): string {
  const [surname, ...rest] = fullName?.trim().split(/\s+/).filter(Boolean) ?? [];
  if (!surname) return "";
  return [surname, ...rest.map((w) => `${w.charAt(0).toLocaleUpperCase("uz")}.`)].join(" ");
}

/** React key of a label: a tube that serves several sections prints one label per section with the same number. */
export const labelKey = (l: Pick<SampleLabel, "sampleNo" | "sectionName">) => `${l.sampleNo}:${l.sectionName ?? ""}`;

/** The number as encoded: at least 6 digits (an even count keeps Code 128 short on a narrow label). */
export const barcodeText = (no: number) => String(no).padStart(6, "0");

/**
 * One 40 x 25 mm tube label: name, Code 128 barcode with the tube's number, section (bold: labels of one tube differ
 * only by it), tube, date, who took the sample and the card number. Black on white only, sized in millimetres so a
 * thermal printer prints it as previewed.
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
  const collector = staffInitials(label.collectedByName);
  return (
    <div className="tube-label flex h-[25mm] w-[40mm] flex-col overflow-hidden bg-white px-[1.5mm] py-[1mm] font-sans leading-tight text-black">
      <div className="truncate text-[9pt] font-bold">{patientName(label.lastName, label.firstName)}</div>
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
        <span className="truncate">{collector}</span>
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
