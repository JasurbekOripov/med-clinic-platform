import { ArrowDownRight, ArrowUpRight, BedDouble, Scissors } from "lucide-react";
import { useTranslation } from "react-i18next";
import { Link } from "react-router";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { formatDate } from "@medclinic/web-ui/lib/format";
import { formatAmount } from "@medclinic/web-ui/lib/money";
import { cn } from "@medclinic/web-ui/lib/utils";
import { useDashboard } from "@/api/hooks";
import type { Dashboard } from "@/api/types";

/** The owner's first look: today, the month, who and what earns, beds and operations. Refreshes every minute. */
export function OwnerDashboard() {
  const { data } = useDashboard(true);
  if (!data) return null;
  return (
    <div className="mb-8 space-y-4">
      <TodayRow d={data} />
      <div className="grid gap-4 lg:grid-cols-3">
        <MonthCard d={data} />
        <Ranking title="home.dash.topDoctors" lines={data.topDoctors} />
        <Ranking title="home.dash.topServices" lines={data.topServices} />
      </div>
    </div>
  );
}

function TodayRow({ d }: { d: Dashboard }) {
  const { t } = useTranslation();
  const today = d.todayTotals;
  const change = d.yesterdayIncome > 0 ? Math.round(((today.income - d.yesterdayIncome) / d.yesterdayIncome) * 100) : null;
  return (
    <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
      <Card className="border-primary/30 bg-primary/5 p-5">
        <div className="text-sm text-muted-foreground">{t("home.dash.todayIncome")}</div>
        <div className="mt-1 text-3xl font-semibold tabular-nums">{formatAmount(today.income)}</div>
        <div className="mt-1 flex items-center gap-1 text-xs text-muted-foreground">
          {change !== null && (
            <span className={cn("inline-flex items-center font-semibold", change >= 0 ? "text-emerald-700" : "text-red-700")}>
              {change >= 0 ? <ArrowUpRight className="size-3.5" /> : <ArrowDownRight className="size-3.5" />}
              {Math.abs(change)}%
            </span>
          )}
          {t("home.dash.vsYesterday", { amount: formatAmount(d.yesterdayIncome) })}
        </div>
      </Card>
      <Card className="p-5">
        <div className="text-sm text-muted-foreground">{t("home.dash.byMethod")}</div>
        <dl className="mt-2 space-y-0.5 text-sm tabular-nums">
          {(["cash", "card", "transfer"] as const).map((k) => (
            <div key={k} className="flex justify-between"><dt className="text-muted-foreground">{t(`paymentMethod.${k.toUpperCase()}`)}</dt><dd className="font-medium">{formatAmount(today[k])}</dd></div>
          ))}
        </dl>
      </Card>
      <Card className="p-5">
        <div className="text-sm text-muted-foreground">{t("home.dash.patients")}</div>
        <div className="mt-1 text-3xl font-semibold tabular-nums">{d.todayVisits}</div>
        <div className="mt-1 text-xs text-muted-foreground">{t("home.dash.newPatients", { count: d.todayNewPatients })}</div>
      </Card>
      <Card className="grid grid-cols-2 gap-3 p-5">
        <Link to="/inpatient" className="rounded-lg hover:bg-muted">
          <BedDouble className="size-5 text-primary" aria-hidden />
          <div className="mt-1 text-xl font-semibold tabular-nums">{d.beds.occupied}/{d.beds.total}</div>
          <div className="text-xs text-muted-foreground">{t("home.dash.beds")}</div>
        </Link>
        <Link to="/operations" className="rounded-lg hover:bg-muted">
          <Scissors className="size-5 text-primary" aria-hidden />
          <div className="mt-1 text-xl font-semibold tabular-nums">{d.operations.done}/{d.operations.planned + d.operations.done}</div>
          <div className="text-xs text-muted-foreground">{t("home.dash.operations")}</div>
        </Link>
      </Card>
    </div>
  );
}

/** The month so far with a bar per day of the last 30 days (hover shows the day and amount). */
function MonthCard({ d }: { d: Dashboard }) {
  const { t } = useTranslation();
  const max = Math.max(1, ...d.last30Days.map((x) => x.income));
  return (
    <Card className="p-5">
      <div className="text-sm text-muted-foreground">{t("home.dash.month")}</div>
      <div className="mt-1 text-2xl font-semibold tabular-nums">{formatAmount(d.monthTotals.income)} <span className="text-sm font-normal text-muted-foreground">{t("common.sum")}</span></div>
      <div className="text-xs text-muted-foreground">{t("home.dash.monthNet", { amount: formatAmount(d.monthTotals.net), visits: d.monthVisits })}</div>
      <div className="mt-4 flex h-24 items-end gap-[3px]" role="img" aria-label={t("home.dash.chart")}>
        {d.last30Days.map((x) => (
          <div
            key={x.day}
            title={`${formatDate(x.day)}: ${formatAmount(x.income)}`}
            className={cn("flex-1 rounded-t-sm", x.day === d.today ? "bg-primary" : "bg-primary/35")}
            style={{ height: `${Math.max(2, (x.income / max) * 100)}%` }}
          />
        ))}
      </div>
      <div className="mt-1 flex justify-between text-[10px] text-muted-foreground"><span>{formatDate(d.last30Days[0]?.day)}</span><span>{formatDate(d.today)}</span></div>
    </Card>
  );
}

function Ranking({ title, lines }: { title: string; lines: Dashboard["topDoctors"] }) {
  const { t } = useTranslation();
  const max = Math.max(1, ...lines.map((l) => l.amount));
  return (
    <Card className="p-5">
      <div className="mb-3 text-sm text-muted-foreground">{t(title)}</div>
      {lines.length === 0 ? (
        <p className="text-sm text-muted-foreground">{t("home.dash.none")}</p>
      ) : (
        <ol className="space-y-2.5">
          {lines.map((l, i) => (
            <li key={`${l.name}-${i}`}>
              <div className="flex items-baseline justify-between gap-2 text-sm">
                <span className="truncate font-medium">{l.name}</span>
                <span className="shrink-0 tabular-nums">{formatAmount(l.amount)}</span>
              </div>
              <div className="mt-1 h-1.5 rounded-full bg-muted">
                <div className="h-1.5 rounded-full bg-primary/70" style={{ width: `${(l.amount / max) * 100}%` }} />
              </div>
            </li>
          ))}
        </ol>
      )}
    </Card>
  );
}
