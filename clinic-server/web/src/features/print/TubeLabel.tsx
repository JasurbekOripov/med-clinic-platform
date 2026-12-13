import JsBarcode from "jsbarcode";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import type { SampleLabel } from "@/api/types";

/** "Karimova D.": surname and the first letter of the name, as the lab writes it on a tube. */
export function shortName(lastName?: string | null, firstName?: string | null): string {
  const initial = firstName?.trim().charAt(0);
  return [lastName?.trim(), initial ? `${initial.toLocaleUpperCase("uz")}.` : ""].filter(Boolean).join(" ") || "—";
}

/** The number as encoded: at least 6 digits (an even count keeps Code 128 short on a narrow label). */
export const barcodeText = (no: number) => String(no).padStart(6, "0");

/**
 * One 40 x 25 mm tube label: name, Code 128 barcode with its number, section, tube and date. Black on white only,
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
    svg.current.style.height = "10mm";
  }, [text]);
  const details = [label.sectionName, label.tubeName].filter(Boolean).join(" · ");
  return (
    <div className="tube-label flex h-[25mm] w-[40mm] flex-col overflow-hidden bg-white px-[1.5mm] py-[1mm] font-sans leading-tight text-black">
      <div className="flex items-baseline justify-between gap-1">
        <span className="truncate text-[9pt] font-bold">{shortName(label.lastName, label.firstName)}</span>
        {label.cardNo != null && <span className="shrink-0 text-[6pt]">{t("patients.card")} {label.cardNo}</span>}
      </div>
      <svg ref={svg} role="img" aria-label={text} className="mx-auto mt-[0.5mm] block" />
      <div className="text-center font-mono text-[7pt] tracking-wider">{text}</div>
      <div className="flex justify-between gap-1 text-[6pt]">
        <span className="truncate">{details}</span>
        {label.collectedAt && <span className="shrink-0">{formatDateTime(label.collectedAt)}</span>}
      </div>
    </div>
  );
}

/** Labels one per page, for `printDocument("label")`. */
export function TubeLabels({ labels }: { labels: SampleLabel[] }) {
  return (
    <>
      {labels.map((l) => (
        <div key={l.sampleNo} className="print-page">
          <TubeLabel label={l} />
        </div>
      ))}
    </>
  );
}
