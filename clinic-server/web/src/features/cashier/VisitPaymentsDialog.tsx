import { ArrowRightLeft, Printer } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { EmptyState, ErrorState, Spinner } from "@medclinic/web-ui/components/Common";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Dialog, DialogContent, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { errorMessage } from "@medclinic/web-ui/lib/errors";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import { formatAmount } from "@medclinic/web-ui/lib/money";
import { toast } from "sonner";
import { useReprint, useVisitPayments } from "@/api/hooks";
import { usePermissions } from "@/features/auth/permissions";
import { ChangeMethodDialog } from "./ChangeMethodDialog";
import type { Payment, Visit } from "@/api/types";
import { ReceiptDialog } from "./ReceiptDialog";

/** Payments of one visit; a reprint is recorded on the server and printed marked "COPY". */
export function VisitPaymentsDialog({ visit, onClose }: { visit: Visit; onClose: () => void }) {
  const { t } = useTranslation();
  const { data, isPending, error, refetch } = useVisitPayments(visit.id);
  const reprint = useReprint();
  const [copy, setCopy] = React.useState<Payment | null>(null);
  const [changing, setChanging] = React.useState<Payment | null>(null);
  const { can } = usePermissions();

  if (copy) return <ReceiptDialog payment={copy} copy onClose={() => setCopy(null)} />;

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{t("cashier.visitReceipts", { no: visit.visitNo })}</DialogTitle>
        <div className="mt-4">
          {isPending ? (
            <Spinner />
          ) : error ? (
            <ErrorState error={error} onRetry={() => void refetch()} />
          ) : data.length === 0 ? (
            <EmptyState text={t("cashier.noReceipts")} />
          ) : (
            <ul className="divide-y divide-border rounded-lg border border-border">
              {data.map((p) => (
                <li key={p.id} className="px-4 py-3">
                  <div className="flex items-baseline justify-between gap-3">
                    <div className="font-medium">{t("cashier.receiptTitle", { no: p.receiptNo })}</div>
                    <div className="font-semibold tabular-nums">{formatAmount(p.amount)}</div>
                  </div>
                  <div className="text-sm text-muted-foreground">
                    {formatDateTime(p.createdAt)} · {p.method ? t(`paymentMethod.${p.method}`) : p.parts.map((x) => `${t(`paymentMethod.${x.method}`)} ${formatAmount(x.amount)}`).join(" + ")} · {p.slips.map((s) => s.label).join(", ") || "—"}
                  </div>
                  {p.corrections.map((c, i) => (
                    <div key={i} className="mt-1 rounded-md bg-amber-50 px-2 py-1 text-xs text-amber-900">
                      {t("cashier.methodChanged", { from: t(`paymentMethod.${c.oldMethod}`), to: t(`paymentMethod.${c.newMethod}`), by: c.byName, at: formatDateTime(c.at) })} — {c.reason}
                    </div>
                  ))}
                  <div className="mt-2 flex flex-wrap justify-end gap-2">
                    {can("PAYMENT_CORRECT") && p.method && (
                      <Button size="sm" variant="ghost" onClick={() => setChanging(p)}>
                        <ArrowRightLeft /> {t("cashier.changeMethodShort")}
                      </Button>
                    )}
                    <Button
                      size="sm"
                      variant="secondary"
                      disabled={reprint.isPending}
                      onClick={() => reprint.mutate(p.id, { onSuccess: setCopy, onError: (e) => toast.error(errorMessage(t, e)) })}
                    >
                      <Printer /> {t("cashier.reprint")}
                    </Button>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </div>
        <DialogFooter>
          <Button type="button" variant="ghost" onClick={onClose}>{t("common.close")}</Button>
        </DialogFooter>
        {changing?.method && <ChangeMethodDialog payment={{ ...changing, method: changing.method }} onClose={() => setChanging(null)} />}
      </DialogContent>
    </Dialog>
  );
}
