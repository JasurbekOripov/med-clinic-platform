import { useTranslation } from "react-i18next";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import type { Conclusion, Patient, PrintSettings } from "@/api/types";
import { A4Page, DocumentTitle, LetterheadHeader, PatientBox, SignatureFooter } from "./Letterhead";

/**
 * A4 conclusion on the clinic's letterhead. Everything except the doctor's text is filled in automatically:
 * logo and clinic details (Settings), title, patient block, date, the doctor's name with signature image and a place
 * for the stamp.
 */
export function ConclusionDocument({ conclusion, patient, clinic }: { conclusion: Conclusion; patient: Patient; clinic: PrintSettings | undefined }) {
  const { t } = useTranslation();
  return (
    <A4Page>
      <LetterheadHeader clinic={clinic} />
      <DocumentTitle title={conclusion.title} subtitle={formatDateTime(conclusion.createdAt)} />
      <PatientBox patient={patient} />
      {conclusion.body && <div className="mt-6 whitespace-pre-line text-justify">{conclusion.body}</div>}
      {conclusion.prescriptions.length > 0 && (
        <section className="mt-6">
          <div className="font-sans text-[10pt] font-bold uppercase tracking-wide">{t("conclusions.prescriptions")}</div>
          <table className="mt-1.5 w-full border-collapse font-sans text-[10pt]">
            <thead>
              <tr className="border-b-2 border-black text-left text-[8.5pt] uppercase tracking-wide">
                <th className="w-6 py-1 pr-2">№</th>
                <th className="py-1 pr-3">{t("conclusions.rxName")}</th>
                <th className="py-1 pr-3">{t("conclusions.rxDose")}</th>
                <th className="py-1 pr-3">{t("conclusions.rxFrequency")}</th>
                <th className="py-1 pr-3">{t("conclusions.rxDays")}</th>
                <th className="py-1">{t("conclusions.rxNote")}</th>
              </tr>
            </thead>
            <tbody>
              {conclusion.prescriptions.map((p, i) => (
                <tr key={i} className="border-b border-neutral-300 align-top">
                  <td className="py-1 pr-2 tabular-nums">{i + 1}.</td>
                  <td className="py-1 pr-3 font-semibold">{p.name}</td>
                  <td className="py-1 pr-3">{p.dose}</td>
                  <td className="py-1 pr-3">{p.frequency}</td>
                  <td className="py-1 pr-3 tabular-nums">{p.days ? t("conclusions.rxDaysValue", { count: p.days }) : ""}</td>
                  <td className="py-1">{p.note}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </section>
      )}
      <div className="flex-1" />
      {conclusion.notes.length > 0 && (
        <section className="mt-6 border-t border-neutral-400 pt-3">
          <div className="font-sans text-[10pt] font-bold uppercase tracking-wide">{t("conclusions.notes")}</div>
          {conclusion.notes.map((n) => (
            <p key={n.id} className="mt-1.5 whitespace-pre-line">
              <span className="font-sans text-[9pt] text-neutral-700">{formatDateTime(n.createdAt)}, {n.authorName}: </span>
              {n.text}
            </p>
          ))}
        </section>
      )}
      <SignatureFooter role={t("conclusions.doctor")} name={conclusion.authorName} signatureUrl={`/api/v1/conclusions/${conclusion.id}/signature`} clinic={clinic} />
    </A4Page>
  );
}
