import type * as React from "react";
import { useTranslation } from "react-i18next";
import { formatDateTime, formatPhone } from "@medclinic/web-ui/lib/format";
import { formatAmount } from "@medclinic/web-ui/lib/money";
import type { Patient, PrintSettings, TicketSlip, Visit } from "@/api/types";

/**
 * 80 mm check Reception prints after registration: the services, the amount to pay and the queue number of every
 * room. The patient takes it to the cashier, who signs it by hand when the money is taken (the cashier prints nothing).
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
    <div className="mx-auto w-[74mm] font-mono text-[11px] leading-snug text-black">
      <div className="text-center">
        {clinic?.hasLogo && <img src="/api/v1/settings/logo" alt="" className="mx-auto mb-1 max-h-14 grayscale" />}
        <div className="text-[13px] font-bold">{clinic?.name}</div>
        {clinic?.address && <div>{clinic.address}</div>}
        {clinic?.phone && <div>{formatPhone(clinic.phone)}</div>}
        <div className="mt-1 font-bold">{t("receipt.registration")}</div>
      </div>
      <Rule />
      <Row left={`${t("receipt.visit")} № ${visit.visitNo}`} right={formatDateTime(visit.createdAt)} />
      {patient && <Row left={t("receipt.patient")} right={`${patient.fullName} (${patient.cardNo})`} />}

      {slips.length > 0 && (
        <>
          <Rule />
          {slips.map((s) => (
            <div key={s.id} className="mb-1 flex items-baseline justify-between gap-2">
              <span className="text-[20px] font-bold">{s.label}</span>
              <span className="text-right">{s.queueName}{s.room ? `, ${t("queues.room", { room: s.room })}` : ""}</span>
            </div>
          ))}
        </>
      )}

      <Rule />
      {items.map((i) => (
        <div key={i.id} className="mb-1">
          <div className="font-semibold">{i.serviceName}</div>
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
        left={<span className="text-[13px] font-bold">{t("receipt.toPay")}</span>}
        right={<span className="text-[13px] font-bold">{formatAmount(visit.unpaid)} {t("common.sum")}</span>}
      />
      <div className="mt-6">{t("receipt.cashierSign")}</div>
      <div className="mt-5 border-t border-black" />
      {clinic?.receiptFooter && (
        <>
          <Rule />
          <div className="whitespace-pre-line text-center">{clinic.receiptFooter}</div>
        </>
      )}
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
  return <div className="my-1.5 border-t border-dashed border-black" />;
}
