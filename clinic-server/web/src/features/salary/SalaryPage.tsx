import { Download, Trash2 } from "lucide-react";
import type { TFunction } from "i18next";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { downloadFile } from "@medclinic/web-ui/api/client";
import { ErrorState, FormError, PageHeader, Spinner } from "@medclinic/web-ui/components/Common";
import { Field } from "@medclinic/web-ui/components/Field";
import { Badge, type BadgeTone } from "@medclinic/web-ui/components/ui/badge";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Dialog, DialogContent, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Input, MoneyInput, Select } from "@medclinic/web-ui/components/ui/input";
import { errorMessage, fieldErrors } from "@medclinic/web-ui/lib/errors";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import { formatAmount } from "@medclinic/web-ui/lib/money";
import { cn } from "@medclinic/web-ui/lib/utils";
import { usePayroll, usePayrollActions } from "@/api/hooks";
import type { AdjustmentKind, Payroll, Payslip, PayKind } from "@/api/types";

const KIND_TONE: Record<AdjustmentKind, BadgeTone> = { BONUS: "green", ADVANCE: "blue", FINE: "red" };

/**
 * Monthly salary sheet: everyone's fixed pay, an optional share of their services, bonuses, advances and fines.
 * Click a person to set their pay or to add this month's bonus, advance or fine.
 */
export function SalaryPage() {
  const { t, i18n } = useTranslation();
  // Starts with the server's month; the PC's own clock is not trusted for that.
  const [month, setMonth] = React.useState<string | undefined>(undefined);
  const { data, isPending, error, refetch } = usePayroll(month);
  const thisMonth = data?.currentMonth;
  const [open, setOpen] = React.useState<string | null>(null);
  const [showAll, setShowAll] = React.useState(false);

  const lines = data?.lines ?? [];
  const paid = lines.filter((l) => l.agreed || l.monthly || l.share || l.inpatientShare || l.bonus || l.advance || l.fine);
  const shown = showAll ? lines : paid;
  const sum = (f: (l: Payslip) => number) => paid.reduce((a, l) => a + f(l), 0);
  const selected = lines.find((l) => l.staffId === open);

  return (
    <>
      <PageHeader
        title={t("salary.title")}
        subtitle={t("salary.subtitle")}
        actions={
          <div className="flex items-center gap-2">
            <Input type="month" aria-label={t("salary.month")} className="w-44" value={month ?? data?.month ?? ""} max={thisMonth} onChange={(e) => e.target.value && setMonth(e.target.value)} />
            <Button
              variant="secondary"
              disabled={!data}
              onClick={() => void downloadFile(`/api/v1/payroll/export?month=${data?.month}&lang=${i18n.language}`, `ish-haqi-${data?.month}.xlsx`).catch((e) => toast.error(errorMessage(t, e)))}
            >
              <Download /> Excel
            </Button>
          </div>
        }
      />
      {isPending ? (
        <Spinner />
      ) : error ? (
        <ErrorState error={error} onRetry={() => void refetch()} />
      ) : (
        <>
          {!data.editable && <p className="mb-3 rounded-lg bg-muted px-4 py-2 text-sm text-muted-foreground">{t("salary.closed")}</p>}
          <Card className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead className="bg-muted/40 text-left text-xs uppercase text-muted-foreground">
                <tr>
                  <th className="px-5 py-2.5">{t("salary.staff")}</th>
                  <th className="px-3 py-2.5 text-right">{t("salary.monthly")}</th>
                  <th className="px-3 py-2.5 text-right">{t("salary.share")}</th>
                  <th className="px-3 py-2.5 text-right">{t("salary.inpatientShare")}</th>
                  <th className="px-3 py-2.5 text-right">{t("salary.kind.BONUS")}</th>
                  <th className="px-3 py-2.5 text-right">{t("salary.kind.ADVANCE")}</th>
                  <th className="px-3 py-2.5 text-right">{t("salary.kind.FINE")}</th>
                  <th className="px-5 py-2.5 text-right">{t("salary.total")}</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {shown.length === 0 && (
                  <tr><td colSpan={8} className="px-5 py-4 text-muted-foreground">{t("salary.empty")}</td></tr>
                )}
                {shown.map((l) => (
                  <tr key={l.staffId} className="cursor-pointer hover:bg-muted/40" onClick={() => setOpen(l.staffId)}>
                    <td className="px-5 py-2.5 font-medium">{l.fullName}</td>
                    <td className="px-3 py-2.5 text-right tabular-nums">
                      {l.monthly ? formatAmount(l.monthly) : <span className="text-muted-foreground">—</span>}
                      {l.agreed > 0 && l.daysWorked < l.daysInMonth && (
                        <div className="text-xs text-muted-foreground">
                          {t("salary.daysWorked", { days: l.daysWorked, of: l.daysInMonth, amount: formatAmount(l.agreed) })}
                        </div>
                      )}
                    </td>
                    <td className="px-3 py-2.5 text-right tabular-nums">
                      {l.shareKind ? (
                        <>
                          {formatAmount(l.share)}
                          <div className="text-xs text-muted-foreground">{shareRule(t, l.shareKind, l.shareValue)} · {t("salary.servicesCount", { count: l.services })}</div>
                        </>
                      ) : <span className="text-muted-foreground">—</span>}
                    </td>
                    <td className="px-3 py-2.5 text-right tabular-nums">
                      {l.inpatientKind || l.inpatientShare ? (
                        <>
                          {formatAmount(l.inpatientShare)}
                          <div className="text-xs text-muted-foreground">
                            {l.inpatientKind ? `${inpatientRule(t, l.inpatientKind, l.inpatientValue)} · ` : ""}{t("salary.bedDaysCount", { count: l.inpatientDays })}
                          </div>
                        </>
                      ) : <span className="text-muted-foreground">—</span>}
                    </td>
                    <Money value={l.bonus} />
                    <Money value={l.advance} minus />
                    <Money value={l.fine} minus />
                    <td className={cn("px-5 py-2.5 text-right font-semibold tabular-nums", l.total < 0 && "text-red-700")}>{formatAmount(l.total)}</td>
                  </tr>
                ))}
              </tbody>
              {paid.length > 0 && (
                <tfoot className="border-t-2 border-border font-semibold">
                  <tr>
                    <td className="px-5 py-2.5">{t("salary.sum")}</td>
                    <Money value={sum((l) => l.monthly)} />
                    <Money value={sum((l) => l.share)} />
                    <Money value={sum((l) => l.inpatientShare)} />
                    <Money value={sum((l) => l.bonus)} />
                    <Money value={sum((l) => l.advance)} minus />
                    <Money value={sum((l) => l.fine)} minus />
                    <td className="px-5 py-2.5 text-right tabular-nums">{formatAmount(sum((l) => l.total))} {t("common.sum")}</td>
                  </tr>
                </tfoot>
              )}
            </table>
          </Card>
          <label className="mt-3 flex cursor-pointer items-center gap-2 text-sm text-muted-foreground">
            <input type="checkbox" className="size-4 accent-primary" checked={showAll} onChange={(e) => setShowAll(e.target.checked)} />
            {t("salary.showAll", { count: lines.length - paid.length })}
          </label>
        </>
      )}
      {selected && data && <StaffPayDialog line={selected} sheet={data} onClose={() => setOpen(null)} />}
    </>
  );
}

function Money({ value, minus }: { value: number; minus?: boolean }) {
  return <td className="px-3 py-2.5 text-right tabular-nums">{value ? `${minus ? "−" : ""}${formatAmount(value)}` : <span className="text-muted-foreground">—</span>}</td>;
}

function shareRule(t: TFunction, kind: PayKind, value: number | null | undefined): string {
  return kind === "PERCENT" ? `${value}%` : t("salary.perServiceShort", { amount: formatAmount(value ?? 0) });
}

/** "10%" or "50 000 soʻm / kun": the inpatient rule pays per paid bed-day. */
function inpatientRule(t: TFunction, kind: PayKind, value: number | null | undefined): string {
  return kind === "PERCENT" ? `${value}%` : t("salary.perDayShort", { amount: formatAmount(value ?? 0) });
}

function StaffPayDialog({ line, sheet, onClose }: { line: Payslip; sheet: Payroll; onClose: () => void }) {
  const { t } = useTranslation();
  const { setPay, add, remove } = usePayrollActions();
  const [monthly, setMonthly] = React.useState<number | null>(line.agreed || null);
  const [withShare, setWithShare] = React.useState(line.shareKind != null);
  const [shareKind, setShareKind] = React.useState<PayKind>(line.shareKind ?? "PERCENT");
  const [shareValue, setShareValue] = React.useState<number | null>(line.shareValue ?? null);
  const [withInpatient, setWithInpatient] = React.useState(line.inpatientKind != null);
  const [inpatientKind, setInpatientKind] = React.useState<PayKind>(line.inpatientKind ?? "PERCENT");
  const [inpatientValue, setInpatientValue] = React.useState<number | null>(line.inpatientValue ?? null);
  const [kind, setKind] = React.useState<AdjustmentKind>("BONUS");
  const [amount, setAmount] = React.useState<number | null>(null);
  const [note, setNote] = React.useState("");
  const payErrors = fieldErrors(t, setPay.error);
  const addErrors = fieldErrors(t, add.error);
  const adjustments = sheet.adjustments.filter((a) => a.staffId === line.staffId);
  const shareOk = !withShare || (shareValue !== null && (shareKind === "FIXED" || shareValue <= 100));
  const inpatientOk = !withInpatient || (inpatientValue !== null && (inpatientKind === "FIXED" || inpatientValue <= 100));

  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent wide>
        <DialogTitle>{line.fullName}</DialogTitle>
        <form
          className="mt-5 space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            setPay.mutate(
              {
                staffId: line.staffId,
                monthly: monthly ?? 0,
                ...(withShare && shareValue !== null ? { shareKind, shareValue } : {}),
                ...(withInpatient && inpatientValue !== null ? { inpatientKind, inpatientValue } : {}),
              },
              { onSuccess: () => toast.success(t("common.saved")) },
            );
          }}
        >
          <Field label={t("salary.monthlyLabel")} error={payErrors.monthly} hint={t("salary.monthlyHint")}>
            <MoneyInput autoFocus value={monthly} onValueChange={setMonthly} suffix={t("common.sum")} />
          </Field>
          <label className="flex cursor-pointer items-center gap-3 text-sm">
            <input type="checkbox" className="size-4 accent-primary" checked={withShare} onChange={(e) => setWithShare(e.target.checked)} />
            {t("salary.addShare")}
          </label>
          {withShare && (
            <div className="grid gap-4 sm:grid-cols-2">
              <Field label={t("salary.shareKind")}>
                <Select value={shareKind} onChange={(e) => { setShareKind(e.target.value as PayKind); setShareValue(null); }}>
                  <option value="PERCENT">{t("salary.percentOption")}</option>
                  <option value="FIXED">{t("salary.perServiceOption")}</option>
                </Select>
              </Field>
              <Field label={shareKind === "PERCENT" ? t("salary.percent") : t("salary.perService")} error={payErrors.value}>
                <MoneyInput value={shareValue} onValueChange={setShareValue} suffix={shareKind === "PERCENT" ? "%" : t("common.sum")} />
              </Field>
            </div>
          )}
          <label className="flex cursor-pointer items-center gap-3 text-sm">
            <input type="checkbox" className="size-4 accent-primary" checked={withInpatient} onChange={(e) => setWithInpatient(e.target.checked)} />
            {t("salary.addInpatient")}
          </label>
          {withInpatient && (
            <div className="grid gap-4 sm:grid-cols-2">
              <Field label={t("salary.shareKind")} hint={t("salary.inpatientHint")}>
                <Select value={inpatientKind} onChange={(e) => { setInpatientKind(e.target.value as PayKind); setInpatientValue(null); }}>
                  <option value="PERCENT">{t("salary.inpatientPercentOption")}</option>
                  <option value="FIXED">{t("salary.perDayOption")}</option>
                </Select>
              </Field>
              <Field label={inpatientKind === "PERCENT" ? t("salary.percent") : t("salary.perDay")} error={payErrors.inpatientValue}>
                <MoneyInput value={inpatientValue} onValueChange={setInpatientValue} suffix={inpatientKind === "PERCENT" ? "%" : t("common.sum")} />
              </Field>
            </div>
          )}
          <FormError error={setPay.error} />
          <div className="flex justify-end">
            <Button type="submit" disabled={setPay.isPending || !shareOk || !inpatientOk}>{t("salary.savePay")}</Button>
          </div>
        </form>

        <div className="mt-6 border-t border-border pt-5">
          <div className="mb-3 font-semibold">{t("salary.adjustmentsOf", { month: sheet.month })}</div>
          {adjustments.length === 0 ? (
            <p className="text-sm text-muted-foreground">{t("salary.noAdjustments")}</p>
          ) : (
            <ul className="divide-y divide-border text-sm">
              {adjustments.map((a) => (
                <li key={a.id} className="flex items-center gap-3 py-2">
                  <Badge tone={KIND_TONE[a.kind]}>{t(`salary.kind.${a.kind}`)}</Badge>
                  <span className="font-semibold tabular-nums">{formatAmount(a.amount)}</span>
                  <span className="min-w-0 flex-1 truncate">{a.note}</span>
                  <span className="text-xs text-muted-foreground">{a.createdByName}, {formatDateTime(a.createdAt)}</span>
                  {sheet.editable && (
                    <Button size="icon" variant="ghost" aria-label={t("common.delete")} disabled={remove.isPending} onClick={() => remove.mutate(a.id)}>
                      <Trash2 />
                    </Button>
                  )}
                </li>
              ))}
            </ul>
          )}
          {sheet.editable && (
            <form
              className="mt-4 grid gap-3 sm:grid-cols-[9rem_10rem_1fr_auto] sm:items-end"
              onSubmit={(e) => {
                e.preventDefault();
                if (amount === null) return;
                add.mutate(
                  { staffId: line.staffId, month: sheet.month, kind, amount, note: note.trim() || undefined },
                  { onSuccess: () => { setAmount(null); setNote(""); toast.success(t("common.saved")); } },
                );
              }}
            >
              <Field label={t("salary.adjustmentKind")}>
                <Select value={kind} onChange={(e) => setKind(e.target.value as AdjustmentKind)}>
                  {(["BONUS", "ADVANCE", "FINE"] as const).map((k) => <option key={k} value={k}>{t(`salary.kind.${k}`)}</option>)}
                </Select>
              </Field>
              <Field label={t("salary.amount")} error={addErrors.amount}>
                <MoneyInput value={amount} onValueChange={setAmount} suffix={t("common.sum")} />
              </Field>
              <Field label={t("salary.note")} optional={kind === "BONUS"} error={addErrors.note}>
                <Input value={note} maxLength={300} onChange={(e) => setNote(e.target.value)} />
              </Field>
              <Button type="submit" disabled={add.isPending || !amount || (kind !== "BONUS" && !note.trim())}>{t("salary.add")}</Button>
            </form>
          )}
        </div>
        <DialogFooter>
          <Button variant="ghost" onClick={onClose}>{t("common.close")}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
