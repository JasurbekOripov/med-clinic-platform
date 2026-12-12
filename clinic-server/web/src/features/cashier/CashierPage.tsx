import { Banknote, CreditCard, Landmark, Split, Search, Wallet } from "lucide-react";
import * as React from "react";
import { type TFunction } from "i18next";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { EmptyState, ErrorState, FormError, PageHeader, Pagination, Segmented, Spinner } from "@medclinic/web-ui/components/Common";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Input, MoneyInput } from "@medclinic/web-ui/components/ui/input";
import { formatDateTime } from "@medclinic/web-ui/lib/format";
import { formatAmount } from "@medclinic/web-ui/lib/money";
import { cn } from "@medclinic/web-ui/lib/utils";
import { usePay, useUnpaidVisits } from "@/api/hooks";
import type { Payment, PaymentMethod, UnpaidVisit } from "@/api/types";
import { matchesSearch } from "@/features/catalog/search";
import { usePermissions } from "@/features/auth/permissions";
import { DebtsList, ShiftsReport } from "./DebtsAndShifts";
import { ReceiptDialog } from "./ReceiptDialog";
import { ShiftPanel } from "./ShiftPanel";

const METHODS: { value: PaymentMethod; icon: typeof Banknote }[] = [
  { value: "CASH", icon: Banknote },
  { value: "CARD", icon: CreditCard },
  { value: "TRANSFER", icon: Landmark },
];

const REST_METHODS = METHODS.filter((m) => m.value !== "CASH");

/** "Naqd 50 000 + Karta 100 000": how one payment is split between methods. */
function partsText(t: TFunction, parts: readonly { method: PaymentMethod; amount: number }[]): string {
  return parts.map((p) => `${t(`paymentMethod.${p.method}`)} ${formatAmount(p.amount)}`).join(" + ");
}

/** Cashier's desk: unpaid visits on the left (refreshes by itself), the chosen visit's services and payment on the right. */
export function CashierPage() {
  const { t } = useTranslation();
  const { can } = usePermissions();
  const [tab, setTab] = React.useState<"desk" | "debts" | "shifts">("desk");
  const tabs = [
    { value: "desk" as const, label: t("cashier.desk") },
    ...(can("DEBT_VIEW") ? [{ value: "debts" as const, label: t("debts.title") }] : []),
    ...(can("REPORTS_VIEW") ? [{ value: "shifts" as const, label: t("shift.reportsTab") }] : []),
  ];
  return (
    <>
      <PageHeader title={t("cashier.title")} subtitle={t("cashier.subtitle")} />
      {tabs.length > 1 && <div className="mb-5"><Segmented value={tab} onChange={setTab} options={tabs} /></div>}
      {tab === "desk" ? <Desk /> : tab === "debts" ? <DebtsList /> : <ShiftsReport />}
    </>
  );
}

function Desk() {
  const { t } = useTranslation();
  const [page, setPage] = React.useState(0);
  const [text, setText] = React.useState("");
  const [selectedId, setSelectedId] = React.useState<string | null>(null);
  const [receipt, setReceipt] = React.useState<Payment | null>(null);
  const { data, isPending, error, refetch } = useUnpaidVisits(page);

  const visible = (data?.items ?? []).filter((v) => matchesSearch(text, v.patient?.fullName, v.patient ? String(v.patient.cardNo) : null, String(v.visitNo)));
  const selected = data?.items.find((v) => v.visitId === selectedId) ?? null;

  return (
    <>
      <ShiftPanel />
      <div className="grid items-start gap-5 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.2fr)]">
        <Card className="overflow-hidden">
          <div className="border-b border-border p-3">
            <div className="relative">
              <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" aria-hidden />
              <Input type="search" value={text} onChange={(e) => setText(e.target.value)} placeholder={t("cashier.searchPlaceholder")} className="pl-9" />
            </div>
          </div>
          {isPending ? (
            <Spinner />
          ) : error ? (
            <ErrorState error={error} onRetry={() => void refetch()} />
          ) : visible.length === 0 ? (
            <EmptyState text={t("cashier.nothingToPay")} />
          ) : (
            <>
              <ul className="divide-y divide-border" role="listbox" aria-label={t("cashier.title")}>
                {visible.map((v) => (
                  <li key={v.visitId} role="option" aria-selected={v.visitId === selectedId}>
                    <button
                      type="button"
                      onClick={() => setSelectedId(v.visitId)}
                      className={cn("flex w-full items-center gap-3 px-4 py-3 text-left transition-colors", v.visitId === selectedId ? "bg-primary/10" : "hover:bg-muted")}
                    >
                      <div className="min-w-0 flex-1">
                        <div className="truncate font-medium">{v.patient?.fullName ?? "—"}</div>
                        <div className="text-xs text-muted-foreground">
                          {t("patients.card")} {v.patient?.cardNo} · {t("visits.number", { no: v.visitNo })} · {formatDateTime(v.createdAt)}
                        </div>
                      </div>
                      <div className="text-right font-semibold tabular-nums">{formatAmount(v.total)}</div>
                    </button>
                  </li>
                ))}
              </ul>
              <Pagination page={page} totalPages={data.totalPages} onPage={setPage} />
            </>
          )}
        </Card>

        {selected ? (
          <PaymentPanel key={selected.visitId} visit={selected} onPaid={(p) => {
            // The cashier signs Reception's check by hand; printing a receipt here is optional.
            toast.success(t("cashier.paidDone", { amount: formatAmount(p.amount) }), {
              // A split shows both parts, so "150 000 paid" never hides that part of it went to the card.
              description: p.parts.length > 1 ? partsText(t, p.parts) : undefined,
              action: { label: t("cashier.printReceipt"), onClick: () => setReceipt(p) },
              duration: 8000,
            });
            setSelectedId(null);
          }} />
        ) : (
          <Card className="hidden lg:block">
            <EmptyState text={t("cashier.chooseVisit")} />
          </Card>
        )}
      </div>
      {receipt && <ReceiptDialog payment={receipt} onClose={() => setReceipt(null)} />}
    </>
  );
}

function PaymentPanel({ visit, onPaid }: { visit: UnpaidVisit; onPaid: (p: Payment) => void }) {
  const { t } = useTranslation();
  const pay = usePay();
  const [chosen, setChosen] = React.useState<Set<string>>(() => new Set(visit.items.map((i) => i.id)));
  const [method, setMethod] = React.useState<PaymentMethod | "SPLIT">("CASH");
  // Split: the cash part is typed, the rest goes to card (or transfer).
  const [cashPart, setCashPart] = React.useState<number | null>(null);
  const [restMethod, setRestMethod] = React.useState<PaymentMethod>("CARD");

  // The list refreshes in the background: forget services that are no longer unpaid (paid elsewhere, cancelled).
  React.useEffect(() => {
    setChosen((c) => new Set([...c].filter((id) => visit.items.some((i) => i.id === id))));
  }, [visit.items]);

  const items = visit.items.filter((i) => chosen.has(i.id));
  const amount = items.reduce((s, i) => s + i.amount, 0);
  const rest = amount - (cashPart ?? 0);
  const splitValid = method !== "SPLIT" || (cashPart !== null && cashPart > 0 && rest > 0);
  const toggle = (id: string, on: boolean) => setChosen((c) => { const n = new Set(c); if (on) n.add(id); else n.delete(id); return n; });

  return (
    <Card className="p-5">
      <div className="mb-4">
        <div className="text-lg font-semibold">{visit.patient?.fullName}</div>
        <div className="text-sm text-muted-foreground">
          {t("patients.card")} {visit.patient?.cardNo} · {t("visits.number", { no: visit.visitNo })}
        </div>
      </div>
      <ul className="mb-5 divide-y divide-border rounded-lg border border-border">
        {visit.items.map((i) => (
          <li key={i.id}>
            <label className="flex cursor-pointer items-center gap-3 px-4 py-3">
              <input type="checkbox" className="size-4 accent-primary" checked={chosen.has(i.id)} onChange={(e) => toggle(i.id, e.target.checked)} />
              <span className="min-w-0 flex-1">
                <span className="block font-medium">{i.serviceName}</span>
                {i.doctorName && <span className="block text-sm text-muted-foreground">{i.doctorName}</span>}
              </span>
              {i.allowed && <span className="text-xs font-medium text-sky-700">{t("visits.allowed")}</span>}
              <span className="text-right tabular-nums">
                <span className="block font-semibold">{formatAmount(i.amount)}</span>
                {i.discount > 0 && <span className="block text-xs text-muted-foreground line-through">{formatAmount(i.price)}</span>}
              </span>
            </label>
          </li>
        ))}
      </ul>

      <div className="mb-5 grid grid-cols-4 gap-2" role="radiogroup" aria-label={t("cashier.method")}>
        {[...METHODS, { value: "SPLIT" as const, icon: Split }].map(({ value, icon: Icon }) => (
          <button
            key={value}
            type="button"
            role="radio"
            aria-checked={method === value}
            onClick={() => setMethod(value)}
            className={cn(
              "flex flex-col items-center gap-1 rounded-xl border px-3 py-3 text-sm font-medium transition-colors",
              method === value ? "border-primary bg-primary/10 text-primary" : "border-border hover:bg-muted",
            )}
          >
            <Icon className="size-5" aria-hidden />
            {value === "SPLIT" ? t("cashier.split") : t(`paymentMethod.${value}`)}
          </button>
        ))}
      </div>

      {method === "SPLIT" && (
        // One full payment by two methods (100 000 = 50 000 cash + 50 000 card): both parts are named, nothing is left owed.
        <div className="mb-5 space-y-3 rounded-xl border border-border p-4">
          <label className="flex items-center justify-between gap-3 text-sm">
            <span className="flex items-center gap-2 font-medium"><Banknote className="size-4 text-muted-foreground" aria-hidden /> {t("paymentMethod.CASH")}</span>
            <MoneyInput value={cashPart} onValueChange={setCashPart} suffix={t("common.sum")} aria-label={t("paymentMethod.CASH")} className="w-48 text-right" autoFocus />
          </label>
          <div className="flex flex-wrap items-center justify-between gap-3 text-sm">
            <span className="font-medium">{t("cashier.restMethod")}</span>
            <div className="flex items-center gap-3">
              <div className="flex gap-1" role="radiogroup" aria-label={t("cashier.restMethod")}>
                {REST_METHODS.map(({ value, icon: Icon }) => (
                  <button
                    key={value}
                    type="button"
                    role="radio"
                    aria-checked={restMethod === value}
                    onClick={() => setRestMethod(value)}
                    className={cn(
                      "flex items-center gap-1.5 rounded-lg border px-3 py-1.5 font-medium transition-colors",
                      restMethod === value ? "border-primary bg-primary/10 text-primary" : "border-border hover:bg-muted",
                    )}
                  >
                    <Icon className="size-4" aria-hidden /> {t(`paymentMethod.${value}`)}
                  </button>
                ))}
              </div>
              <span className={cn("w-36 text-right font-semibold tabular-nums", rest <= 0 && "text-danger")}>
                {formatAmount(Math.max(rest, 0))} {t("common.sum")}
              </span>
            </div>
          </div>
          {!splitValid && cashPart !== null && <p className="text-xs font-medium text-danger">{t("cashier.splitHint")}</p>}
        </div>
      )}

      <div className="mb-4 flex items-baseline justify-between rounded-xl bg-muted px-4 py-4">
        <span className="text-muted-foreground">{t("cashier.toReceive")}</span>
        <span className="text-right">
          <span className="block text-3xl font-semibold tabular-nums">
            {formatAmount(amount)} <span className="text-base font-normal text-muted-foreground">{t("common.sum")}</span>
          </span>
          {method === "SPLIT" && splitValid && (
            <span className="block text-sm text-muted-foreground tabular-nums">{partsText(t, [{ method: "CASH", amount: cashPart ?? 0 }, { method: restMethod, amount: rest }])}</span>
          )}
        </span>
      </div>
      <FormError error={pay.error} />
      <Button
        size="lg"
        className="w-full"
        disabled={items.length === 0 || pay.isPending || !splitValid}
        onClick={() =>
          // mutateAsync, not mutate callbacks: the panel may unmount when the paid visit leaves the list, and the receipt
          // must still open.
          void pay
            .mutateAsync({
              visitId: visit.visitId,
              itemIds: items.map((i) => i.id),
              amount,
              ...(method === "SPLIT"
                ? { parts: [{ method: "CASH" as const, amount: cashPart ?? 0 }, { method: restMethod, amount: rest }] }
                : { method }),
            })
            .then(onPaid, () => undefined)
        }
      >
        <Wallet /> {t("cashier.accept")}
      </Button>
    </Card>
  );
}
