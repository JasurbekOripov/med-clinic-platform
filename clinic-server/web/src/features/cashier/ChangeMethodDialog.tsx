import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { FormError } from "@medclinic/web-ui/components/Common";
import { Field } from "@medclinic/web-ui/components/Field";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Textarea } from "@medclinic/web-ui/components/ui/input";
import { fieldErrors } from "@medclinic/web-ui/lib/errors";
import { formatAmount } from "@medclinic/web-ui/lib/money";
import { cn } from "@medclinic/web-ui/lib/utils";
import { useChangePaymentMethod } from "@/api/hooks";
import type { Payment, PaymentMethod } from "@/api/types";

const METHODS: PaymentMethod[] = ["CASH", "CARD", "TRANSFER"];

/** The Admin fixes a wrongly chosen payment type (only while the cashier's shift is open), with a reason. */
export function ChangeMethodDialog({ payment, onClose }: { payment: Payment & { method: PaymentMethod }; onClose: () => void }) {
  const { t } = useTranslation();
  const change = useChangePaymentMethod();
  const [to, setTo] = React.useState<PaymentMethod | null>(null);
  const [reason, setReason] = React.useState("");
  const errors = fieldErrors(t, change.error);
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{t("cashier.changeMethod")}</DialogTitle>
        <DialogDescription>
          {t("cashier.changeMethodHint", { no: payment.receiptNo, amount: formatAmount(payment.amount), method: t(`paymentMethod.${payment.method}`) })}
        </DialogDescription>
        <div className="mt-5 space-y-4">
          <div className="grid grid-cols-2 gap-2" role="radiogroup" aria-label={t("cashier.newMethod")}>
            {METHODS.filter((m) => m !== payment.method).map((m) => (
              <button
                key={m}
                type="button"
                role="radio"
                aria-checked={to === m}
                onClick={() => setTo(m)}
                className={cn("rounded-lg border px-3 py-2.5 text-sm font-medium", to === m ? "border-primary bg-primary/10 text-primary" : "border-border hover:bg-muted")}
              >
                {t(`paymentMethod.${m}`)}
              </button>
            ))}
          </div>
          {errors.method && <p className="text-xs font-medium text-danger">{errors.method}</p>}
          <Field label={t("cashier.changeReason")} error={errors.reason}>
            <Textarea value={reason} maxLength={500} onChange={(e) => setReason(e.target.value)} className="min-h-20" />
          </Field>
          <FormError error={change.error} />
        </div>
        <DialogFooter>
          <Button variant="ghost" onClick={onClose}>{t("common.cancel")}</Button>
          <Button
            disabled={!to || !reason.trim() || change.isPending}
            onClick={() =>
              to &&
              change
                .mutateAsync({ id: payment.id, from: payment.method, to, reason })
                .then(() => { toast.success(t("common.saved")); onClose(); })
                .catch(() => undefined)
            }
          >
            {t("cashier.changeMethodConfirm")}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
