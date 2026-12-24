import JsBarcode from "jsbarcode";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { formatDateTime, formatPhone } from "@medclinic/web-ui/lib/format";
import { formatAmount } from "@medclinic/web-ui/lib/money";
import type { Patient, PrintSettings, TicketSlip, Visit } from "@/api/types";

/**
 * 80 mm check Reception prints after registration: the services, the amount to pay and the queue number of every
 * room. The patient takes it to the cashier, who signs it by hand when the money is taken (the cashier prints nothing).
 * Owner (2026-12-24): the check was too small to read; large type, roomy lines, the visit number as a barcode and blank
 * paper at the end make it a proper, longer check.
 */
export function VisitCheck({ visit, patient, slips, clinic }: {
  visit: Visit;
  patient: Patient | undefined;
  slips: TicketSlip[];
  clinic: PrintSettings | undefined;
}) {
  const { t } = useTranslation();
  const items = visit.items.filter((i) => i.status !== "CANCELLED" && i.status !== "REFUNDED");
  const discount = items.reduce((sum, i) => sum + i.discount, 0);
  return (
    <div className="mx-auto w-[74mm] pb-[12mm] font-mono text-[14px] leading-normal text-black">
      <div className="text-center">
        {clinic?.hasLogo && <img src="/api/v1/settings/logo" alt="" className="mx-auto mb-2 max-h-20 grayscale" />}
        <div className="text-[19px] font-bold leading-tight">{clinic?.name}</div>
        {clinic?.address && <div>{clinic.address}</div>}
        {clinic?.phone && <div>{formatPhone(clinic.phone)}</div>}
        <div className="mt-2 text-[16px] font-bold uppercase">{t("receipt.registration")}</div>
      </div>
      <Rule />
      <Row left={`${t("receipt.visit")} № ${visit.visitNo}`} right={formatDateTime(visit.createdAt)} />
      {patient && <Row left={t("receipt.patient")} right={`${patient.fullName} (${patient.cardNo})`} />}

      {slips.length > 0 && (
        <>
          <Rule />
          {slips.map((s) => (
            <div key={s.id} className="mb-2 flex items-baseline justify-between gap-2">
              <span className="text-[30px] font-bold leading-none">{s.label}</span>
              <span className="text-right">{s.queueName}{s.room ? `, ${t("queues.room", { room: s.room })}` : ""}</span>
            </div>
          ))}
        </>
      )}

      <Rule />
      {items.map((i) => (
        <div key={i.id} className="mb-2.5">
          <div className="font-bold">{i.serviceName}</div>
          {i.doctorName && <div>{i.doctorName}</div>}
          <Row
            left={i.status === "PAID" ? t("receipt.alreadyPaid") : i.discount ? `${formatAmount(i.price)} − ${formatAmount(i.discount)}` : ""}
            right={formatAmount(i.amount)}
          />
        </div>
      ))}
      <Rule />
      {discount > 0 && <Row left={t("receipt.discount")} right={formatAmount(discount)} />}
      <Row
        left={<span className="text-[18px] font-bold">{t("receipt.toPay")}</span>}
        right={<span className="text-[18px] font-bold">{formatAmount(visit.unpaid)} {t("common.sum")}</span>}
      />
      <div className="mt-8">{t("receipt.cashierSign")}</div>
      <div className="mt-8 border-t border-black" />
      {clinic?.receiptFooter && (
        <>
          <Rule />
          <div className="whitespace-pre-line text-center">{clinic.receiptFooter}</div>
        </>
      )}
      <Rule />
      <VisitBarcode visitNo={visit.visitNo} />
      <div className="mt-2 text-center text-[12px]">{formatDateTime(new Date().toISOString())}</div>
    </div>
  );
}

function Row({ left, right }: { left: React.ReactNode; right: React.ReactNode }) {
  return (
    <div className="flex justify-between gap-2">
      <span className="min-w-0">{left}</span>
      <span className="shrink-0 text-right">{right}</span>
    </div>
  );
}

function Rule() {
  return <div className="my-3 border-t border-dashed border-black" />;
}

/** The visit number as a Code 128 barcode with the number under it. */
function VisitBarcode({ visitNo }: { visitNo: number }) {
  const svg = React.useRef<SVGSVGElement>(null);
  React.useEffect(() => {
    if (!svg.current) return;
    JsBarcode(svg.current, String(visitNo), { format: "CODE128", displayValue: false, margin: 0, height: 50, width: 2 });
    svg.current.setAttribute("preserveAspectRatio", "none");
    svg.current.style.width = "50mm";
    svg.current.style.height = "14mm";
  }, [visitNo]);
  return (
    <div className="text-center">
      <svg ref={svg} role="img" aria-label={String(visitNo)} className="mx-auto block" />
      <div className="mt-1 tracking-widest">№ {visitNo}</div>
    </div>
  );
}
