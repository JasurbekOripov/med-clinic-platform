import { Download, Pencil, Send } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { ErrorState, PageHeader, Segmented, Spinner } from "@medclinic/web-ui/components/Common";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Dialog, DialogContent, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Input, MoneyInput, Select } from "@medclinic/web-ui/components/ui/input";
import { downloadFile } from "@medclinic/web-ui/api/client";
import { errorMessage } from "@medclinic/web-ui/lib/errors";
import { formatDate, todayInTashkent } from "@medclinic/web-ui/lib/format";
import { formatAmount } from "@medclinic/web-ui/lib/money";
import { cn } from "@medclinic/web-ui/lib/utils";
import { usePayRuleActions, usePayRules, useReport } from "@/api/hooks";
import type { PayKind, Report } from "@/api/types";
import { usePermissions } from "@/features/auth/permissions";
import { preset, type PresetKey } from "./period";
import { TelegramDialog } from "./TelegramDialog";

type Tab = "days" | "services" | "doctors" | "agents";
const PRESETS: PresetKey[] = ["today", "yesterday", "week", "month", "lastMonth"];

/** The Admin's money control for any period, with an Excel download of the same figures. */
export function ReportsPage() {
  const { t, i18n } = useTranslation();
  const today = todayInTashkent();
  const [range, setRange] = React.useState(preset("today", today));
  const [tab, setTab] = React.useState<Tab>("days");
  const [telegram, setTelegram] = React.useState(false);
  const { data, isPending, error, refetch, isFetching } = useReport(range.from, range.to);
  const activePreset = PRESETS.find((p) => {
    const r = preset(p, today);
    return r.from === range.from && r.to === range.to;
  });

  return (
    <>
      <PageHeader
        title={t("reports.title")}
        subtitle={t("reports.subtitle")}
        actions={
          <div className="flex gap-2">
          <Button variant="secondary" onClick={() => setTelegram(true)}><Send /> Telegram</Button>
          <Button variant="secondary" onClick={() => void downloadFile(`/api/v1/reports/export?from=${range.from}&to=${range.to}&lang=${i18n.language}`, `hisobot-${range.from}-${range.to}.xlsx`).catch((e) => toast.error(errorMessage(t, e)))}>
            <Download /> {t("reports.excel")}
          </Button>
          </div>
        }
      />
      <div className="mb-5 flex flex-wrap items-center gap-2">
        {PRESETS.map((p) => {
          const r = preset(p, today);
          // On a Monday "today" and "this week" are the same range: highlight only the first.
          const active = p === activePreset;
          return (
            <Button key={p} size="sm" variant={active ? "primary" : "secondary"} onClick={() => setRange(r)}>{t(`reports.preset.${p}`)}</Button>
          );
        })}
        <Input type="date" aria-label={t("shift.from")} value={range.from} max={range.to} onChange={(e) => e.target.value && setRange({ ...range, from: e.target.value })} className="h-8 w-40" />
        <span>—</span>
        <Input type="date" aria-label={t("shift.to")} value={range.to} min={range.from} max={today} onChange={(e) => e.target.value && setRange({ ...range, to: e.target.value })} className="h-8 w-40" />
      </div>
      {isPending ? (
        <Spinner />
      ) : error ? (
        <ErrorState error={error} onRetry={() => void refetch()} />
      ) : (
        <div className={cn(isFetching && "opacity-70")}>
          <Totals report={data} />
          <div className="mb-4 mt-6">
            <Segmented
              value={tab}
              onChange={setTab}
              options={[
                { value: "days", label: t("reports.tab.days") },
                { value: "services", label: t("reports.tab.services") },
                { value: "doctors", label: t("reports.tab.doctors") },
                { value: "agents", label: t("reports.tab.agents") },
              ]}
            />
          </div>
          {tab === "days" && <DaysTable report={data} />}
          {tab === "services" && <ServicesTable report={data} />}
          {tab === "doctors" && <DoctorsTable report={data} />}
          {tab === "agents" && <AgentsTable report={data} />}
        </div>
      )}
      {telegram && <TelegramDialog onClose={() => setTelegram(false)} />}
    </>
  );
}

function Totals({ report }: { report: Report }) {
  const { t } = useTranslation();
  const x = report.totals;
  const tiles: { label: string; value: string; hint?: string; strong?: boolean }[] = [
    { label: t("reports.income"), value: formatAmount(x.income), hint: t("reports.paymentsCount", { count: x.payments }), strong: true },
    { label: t("paymentMethod.CASH"), value: formatAmount(x.cash) },
    { label: t("paymentMethod.CARD"), value: formatAmount(x.card) },
    { label: t("paymentMethod.TRANSFER"), value: formatAmount(x.transfer) },
    { label: t("reports.discounts"), value: formatAmount(x.discount), hint: t("reports.ofGross", { gross: formatAmount(x.gross) }) },
    { label: t("reports.refunds"), value: formatAmount(x.refunds) },
    { label: t("reports.expenses"), value: formatAmount(x.expenses) },
    { label: t("reports.net"), value: formatAmount(x.net), hint: t("reports.netHint"), strong: true },
    { label: t("reports.visits"), value: String(x.visits), hint: t("reports.patientsCount", { count: x.patients }) },
    { label: t("reports.newPatients"), value: String(x.newPatients) },
  ];
  return (
    <div className="grid grid-cols-2 gap-3 md:grid-cols-5">
      {tiles.map((tile) => (
        <Card key={tile.label} className={cn("p-4", tile.strong && "border-primary/30 bg-primary/5")}>
          <div className="text-xs text-muted-foreground">{tile.label}</div>
          <div className={cn("mt-1 tabular-nums", tile.strong ? "text-xl font-semibold" : "text-lg font-medium")}>{tile.value}</div>
          {tile.hint && <div className="text-xs text-muted-foreground">{tile.hint}</div>}
        </Card>
      ))}
    </div>
  );
}

function Table({ head, rows, empty }: { head: string[]; rows: React.ReactNode[][]; empty: string }) {
  if (rows.length === 0) return <Card className="p-6 text-center text-sm text-muted-foreground">{empty}</Card>;
  return (
    <Card className="overflow-x-auto">
      <table className="w-full text-sm">
        <thead className="bg-muted/50 text-left text-xs uppercase tracking-wide text-muted-foreground">
          <tr>{head.map((h, i) => <th key={i} className={cn("px-4 py-2", i > 0 && "text-right")}>{h}</th>)}</tr>
        </thead>
        <tbody className="divide-y divide-border">
          {rows.map((r, i) => (
            <tr key={i}>{r.map((c, j) => <td key={j} className={cn("px-4 py-2", j > 0 && "text-right tabular-nums")}>{c}</td>)}</tr>
          ))}
        </tbody>
      </table>
    </Card>
  );
}

function DaysTable({ report }: { report: Report }) {
  const { t } = useTranslation();
  return (
    <Table
      empty={t("reports.empty")}
      head={[t("reports.day"), t("paymentMethod.CASH"), t("paymentMethod.CARD"), t("paymentMethod.TRANSFER"), t("reports.income"), t("reports.refunds"), t("reports.expenses")]}
      rows={report.days.map((d) => [formatDate(d.day), formatAmount(d.cash), formatAmount(d.card), formatAmount(d.transfer), <b key="i">{formatAmount(d.income)}</b>, formatAmount(d.refunds), formatAmount(d.expenses)])}
    />
  );
}

function ServicesTable({ report }: { report: Report }) {
  const { t } = useTranslation();
  return (
    <Table
      empty={t("reports.empty")}
      head={[t("reports.service"), t("reports.count"), t("reports.gross"), t("reports.discounts"), t("reports.paid")]}
      rows={report.services.map((s) => [
        <span key="n">{s.serviceName}{s.groupName && <span className="text-muted-foreground"> · {s.groupName}</span>}</span>,
        s.count, formatAmount(s.gross), formatAmount(s.discount), <b key="p">{formatAmount(s.net)}</b>,
      ])}
    />
  );
}

function DoctorsTable({ report }: { report: Report }) {
  const { t } = useTranslation();
  const { can } = usePermissions();
  const rules = usePayRules();
  const [editing, setEditing] = React.useState<{ staffId: string; fullName: string; kind: PayKind | null; value: number | null } | null>(null);
  const earned = new Map(report.doctors.map((d) => [d.doctorId, d]));
  const all = (rules.data ?? []).map((r) => ({ rule: r, line: earned.get(r.staffId) }));
  // Doctors who earned in the period but are no longer active still appear.
  const gone = report.doctors.filter((d) => !(rules.data ?? []).some((r) => r.staffId === d.doctorId));
  const ruleText = (kind: PayKind | null | undefined, value: number | null | undefined) =>
    kind == null || value == null ? <span className="text-amber-700">{t("reports.noRule")}</span> : kind === "PERCENT" ? `${value}%` : t("reports.fixedRule", { amount: formatAmount(value) });
  return (
    <>
      <Table
        empty={t("reports.empty")}
        head={[t("reports.doctor"), t("reports.count"), t("reports.paid"), t("reports.rule"), t("reports.earnings"), ""]}
        rows={[
          ...all.map(({ rule, line }) => [
            rule.fullName, line?.services ?? 0, formatAmount(line?.net ?? 0), ruleText(rule.kind, rule.value), <b key="e">{formatAmount(line?.earnings ?? 0)}</b>,
            can("PRICE_LIST_MANAGE") ? (
              <Button key="b" size="icon" variant="ghost" aria-label={t("common.edit")} onClick={() => setEditing({ staffId: rule.staffId, fullName: rule.fullName, kind: rule.kind ?? null, value: rule.value ?? null })}><Pencil /></Button>
            ) : null,
          ]),
          ...gone.map((d) => [d.doctorName, d.services, formatAmount(d.net), ruleText(d.kind, d.value), <b key="e">{formatAmount(d.earnings)}</b>, null]),
        ]}
      />
      <p className="mt-2 text-xs text-muted-foreground">{t("reports.doctorsHint")}</p>
      {editing && <RuleDialog editing={editing} onClose={() => setEditing(null)} />}
    </>
  );
}

function RuleDialog({ editing, onClose }: { editing: { staffId: string; fullName: string; kind: PayKind | null; value: number | null }; onClose: () => void }) {
  const { t } = useTranslation();
  const { save, remove } = usePayRuleActions();
  const [kind, setKind] = React.useState<PayKind>(editing.kind ?? "PERCENT");
  const [value, setValue] = React.useState<number | null>(editing.value);
  const done = () => { toast.success(t("common.saved")); onClose(); };
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{t("reports.ruleTitle", { name: editing.fullName })}</DialogTitle>
        <div className="mt-5 space-y-4">
          <Select value={kind} onChange={(e) => setKind(e.target.value as PayKind)}>
            <option value="PERCENT">{t("reports.kind.PERCENT")}</option>
            <option value="FIXED">{t("reports.kind.FIXED")}</option>
          </Select>
          {kind === "PERCENT" ? (
            <div className="relative w-32">
              <Input inputMode="numeric" value={value ?? ""} onChange={(e) => setValue(e.target.value === "" ? null : Math.min(100, Number(e.target.value.replace(/\D/g, "").slice(0, 3))))} className="pr-8 text-right" aria-label={t("reports.kind.PERCENT")} />
              <span className="pointer-events-none absolute right-3 top-1/2 -translate-y-1/2 text-sm text-muted-foreground">%</span>
            </div>
          ) : (
            <MoneyInput value={value} onValueChange={setValue} suffix={t("common.sum")} aria-label={t("reports.kind.FIXED")} />
          )}
        </div>
        <DialogFooter>
          {editing.kind && <Button variant="ghost" className="mr-auto text-danger" onClick={() => remove.mutate(editing.staffId, { onSuccess: done })}>{t("reports.removeRule")}</Button>}
          <Button variant="ghost" onClick={onClose}>{t("common.cancel")}</Button>
          <Button disabled={value === null || save.isPending} onClick={() => save.mutate({ staffId: editing.staffId, kind, value: value! }, { onSuccess: done, onError: (e) => toast.error(errorMessage(t, e)) })}>{t("common.save")}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function AgentsTable({ report }: { report: Report }) {
  const { t } = useTranslation();
  const total = report.agents.reduce((s, a) => s + a.owed, 0);
  return (
    <>
      <Table
        empty={t("reports.empty")}
        head={[t("reports.agent"), t("reports.paidVisits"), t("reports.owed")]}
        rows={report.agents.map((a) => [a.agentName, a.paidVisits, <b key="o">{formatAmount(a.owed)}</b>])}
      />
      {report.agents.length > 0 && <p className="mt-2 text-right text-sm">{t("reports.agentsTotal", { amount: formatAmount(total) })}</p>}
    </>
  );
}
