import * as React from "react";
import { useTranslation } from "react-i18next";
import { formatDate, formatPhone } from "@medclinic/web-ui/lib/format";
import { cn } from "@medclinic/web-ui/lib/utils";
import type { PrintSettings } from "@/api/types";
import { ageOn } from "@/features/patients/age";

/** One accent colour for printed documents; it prints as dark grey on black-and-white printers. */
export const ACCENT = "#0f766e";

/**
 * A4 page frame: header at the top, [children] in the middle, footer pushed to the bottom of the first page.
 * The page itself has no margin (see `printDocument`), so the 15 mm top and bottom margins are an empty table header
 * and footer, which browsers repeat on every printed page; the side margins come from the centred 180 mm column.
 */
export function A4Page({ children }: { children: React.ReactNode }) {
  return (
    <table className="w-full border-collapse">
      <thead>
        <tr><td className="h-[15mm] p-0" /></tr>
      </thead>
      <tfoot>
        <tr><td className="h-[15mm] p-0" /></tr>
      </tfoot>
      <tbody>
        <tr>
          <td className="p-0">
            {/* 297 mm page − 2 × 15 mm margins, a little less so rounding never adds a blank page. */}
            <article className="mx-auto flex min-h-[262mm] max-w-[180mm] flex-col font-serif text-[11.5pt] leading-relaxed text-black">{children}</article>
          </td>
        </tr>
      </tbody>
    </table>
  );
}

export function LetterheadHeader({ clinic }: { clinic: PrintSettings | undefined }) {
  return (
    <>
      <header className="flex items-center gap-5 pb-3">
        {clinic?.hasLogo && <img src="/api/v1/settings/logo" alt="" className="h-[22mm] w-auto max-w-[45mm] object-contain" />}
        <div className="min-w-0 flex-1">
          <div className="font-sans text-[18pt] font-bold leading-tight" style={{ color: ACCENT }}>{clinic?.name}</div>
          {clinic?.legalName && <div className="font-sans text-[9.5pt] font-semibold">{clinic.legalName}</div>}
          {clinic?.letterhead && <div className="whitespace-pre-line font-sans text-[8.5pt] text-neutral-700">{clinic.letterhead}</div>}
        </div>
        <div className="max-w-[60mm] text-right font-sans text-[9pt] leading-snug">
          {clinic?.address && <div>{clinic.address}</div>}
          {clinic?.phone && <div className="font-semibold">{formatPhone(clinic.phone)}</div>}
        </div>
      </header>
      <div className="h-[1.2mm]" style={{ background: ACCENT }} />
      <div className="mt-[0.6mm] h-[0.3mm] bg-black" />
    </>
  );
}

export function DocumentTitle({ title, subtitle }: { title: string; subtitle?: string }) {
  return (
    <>
      <h1 className="mt-7 text-center font-sans text-[15pt] font-bold uppercase tracking-wider">{title}</h1>
      {subtitle && <div className="mt-1 text-center font-sans text-[9.5pt] text-neutral-700">{subtitle}</div>}
    </>
  );
}

type PatientFacts = { fullName: string; cardNo: number; birthDate: string; gender: string };

export function PatientBox({ patient, extra, facts = [] }: { patient: PatientFacts; extra?: { label: string; value: string }; facts?: { label: string; value: string }[] }) {
  const { t } = useTranslation();
  return (
    <section className="mt-5 grid grid-cols-[auto_1fr_auto_auto] gap-x-4 gap-y-1 rounded border border-neutral-400 px-4 py-3 font-sans text-[10.5pt]">
      <span className="text-neutral-600">{t("conclusions.patient")}:</span>
      <span className="font-bold">{patient.fullName}</span>
      <span className="text-neutral-600">{t("patients.card")}:</span>
      <span className="font-bold">{patient.cardNo}</span>
      <span className="text-neutral-600">{t("patients.birthDate")}:</span>
      <span className="font-semibold">{formatDate(patient.birthDate)} ({t("patients.age", { count: ageOn(patient.birthDate) })})</span>
      <span className="text-neutral-600">{t("patients.gender")}:</span>
      <span className="font-semibold">{t(`gender.${patient.gender}`)}</span>
      {facts.map((f) => (
        <React.Fragment key={f.label}>
          <span className="text-neutral-600">{f.label}:</span>
          <span className="font-semibold">{f.value}</span>
        </React.Fragment>
      ))}
      {extra && (
        <>
          <span className="text-neutral-600">{extra.label}:</span>
          <span className="col-span-3 font-semibold">{extra.value}</span>
        </>
      )}
    </section>
  );
}

/** Name of the responsible person with the signature image over a line, a place for the stamp, and the page footer. */
/** [compact]: a smaller block right under the content (lab results, owner 2026-12-19), instead of the full one. */
export function SignatureFooter({ role, name, signatureUrl, clinic, compact = false }: { role: string; name: string | null | undefined; signatureUrl: string; clinic: PrintSettings | undefined; compact?: boolean }) {
  const { t } = useTranslation();
  const [signature, setSignature] = React.useState(true);
  return (
    <footer className={cn(compact ? "mt-4" : "mt-10", "break-inside-avoid")}>
      <div className={cn("flex items-end gap-6 font-sans", compact ? "text-[9.5pt]" : "text-[10.5pt]")}>
        <div className="min-w-0">
          <div className="text-neutral-600">{role}</div>
          <div className="font-bold">{name}</div>
        </div>
        <div className={cn("relative ml-auto border-b border-black", compact ? "h-[13mm] w-[45mm]" : "h-[20mm] w-[55mm]")}>
          {signature && (
            <img src={signatureUrl} alt="" className={cn("absolute bottom-0 left-1/2 -translate-x-1/2 object-contain", compact ? "max-h-[13mm] max-w-[45mm]" : "max-h-[20mm] max-w-[55mm]")} onError={() => setSignature(false)} />
          )}
          <div className="absolute -bottom-5 w-full text-center text-[8pt] text-neutral-600">{t("conclusions.signature")}</div>
        </div>
        <div className={cn("flex shrink-0 items-center justify-center rounded-full border border-dashed border-neutral-500 text-neutral-500", compact ? "size-[16mm] text-[8pt]" : "size-[24mm] text-[9pt]")}>
          {t("conclusions.stamp")}
        </div>
      </div>
      <div className={cn(compact ? "mt-6" : "mt-8", "border-t border-neutral-300 pt-1.5 text-center font-sans text-[8pt] text-neutral-600")}>
        {[clinic?.name, clinic?.address, clinic?.phone && formatPhone(clinic.phone)].filter(Boolean).join(" · ")}
      </div>
    </footer>
  );
}
