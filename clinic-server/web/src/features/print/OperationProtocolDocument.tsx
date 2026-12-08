import { useTranslation } from "react-i18next";
import { formatDate } from "@medclinic/web-ui/lib/format";
import type { Operation, PrintSettings } from "@/api/types";
import { dayOf, timeOf } from "@/features/operations/time";
import { A4Page, DocumentTitle, LetterheadHeader, PatientBox, SignatureFooter } from "./Letterhead";

/** A4 operation protocol on the letterhead: who, when, what was done, signed by the surgeon. */
export function OperationProtocolDocument({ operation: o, clinic }: { operation: Operation; clinic: PrintSettings | undefined }) {
  const { t } = useTranslation();
  const rows: [string, string][] = [
    [t("operations.procedure"), o.procedure],
    [t("operations.date"), formatDate(dayOf(o.startedAt ?? o.plannedAt))],
    [t("operations.actual"), o.startedAt && o.endedAt ? `${timeOf(o.startedAt)}–${timeOf(o.endedAt)}` : "—"],
    [t("operations.room"), o.roomName ?? "—"],
    [t("operations.surgeon"), o.surgeonName],
    [t("operations.assistants"), o.assistants ?? "—"],
    [t("operations.anesthesiologist"), o.anesthesiologistName ?? "—"],
    [t("operations.anesthesia"), t(`operations.anesthesiaKind.${o.anesthesia}`)],
  ];
  return (
    <A4Page>
      <LetterheadHeader clinic={clinic} />
      <DocumentTitle title={t("operations.protocolTitle")} />
      {o.patient && <PatientBox patient={o.patient} />}
      <table className="mt-4 w-full border-collapse font-sans text-[10pt]">
        <tbody>
          {rows.map(([label, value]) => (
            <tr key={label}>
              <th className="w-48 border border-neutral-500 bg-neutral-100 px-2 py-1 text-left font-semibold">{label}</th>
              <td className="border border-neutral-500 px-2 py-1">{value}</td>
            </tr>
          ))}
        </tbody>
      </table>
      <div className="mt-5 font-sans text-[10pt] font-bold uppercase tracking-wide">{t("operations.protocol")}</div>
      <div className="mt-1.5 whitespace-pre-line text-justify">{o.protocol}</div>
      <div className="flex-1" />
      <SignatureFooter role={t("operations.surgeon")} name={o.surgeonName} signatureUrl={`/api/v1/operations/${o.id}/signature`} clinic={clinic} />
    </A4Page>
  );
}
