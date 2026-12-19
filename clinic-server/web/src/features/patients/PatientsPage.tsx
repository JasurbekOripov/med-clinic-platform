import { Plus, Search, SlidersHorizontal, UserRound, X } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { useNavigate } from "react-router";
import { EmptyState, ErrorState, PageHeader, Pagination, Spinner } from "@medclinic/web-ui/components/Common";
import { Badge } from "@medclinic/web-ui/components/ui/badge";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Input, MoneyInput, Select } from "@medclinic/web-ui/components/ui/input";
import { formatDate, formatDateTime, formatPhone, todayInTashkent } from "@medclinic/web-ui/lib/format";
import { formatAmount } from "@medclinic/web-ui/lib/money";
import { cn } from "@medclinic/web-ui/lib/utils";
import { usePatients, useVisitSearch } from "@/api/hooks";
import type { Patient, VisitSort } from "@/api/types";
import { usePermissions } from "@/features/auth/permissions";
import { ageOn } from "./age";
import { groupByPatient, type PatientGroup } from "./patientGroups";
import { PatientDialog } from "./PatientDialog";
import { filtersOn, NO_FILTERS, preset, searchOf, type VisitFilters } from "./visitFilters";

const SORTS: { value: VisitSort; key: string }[] = [
  { value: "NEWEST", key: "sortNewest" },
  { value: "OLDEST", key: "sortOldest" },
  { value: "AMOUNT_DESC", key: "sortAmountDesc" },
  { value: "AMOUNT_ASC", key: "sortAmountAsc" },
];

/**
 * Reception's main screen: one big search box (name in any script, phone or card number), arrow keys to pick,
 * Enter to open, F2 for a new patient. No mouse needed. Staff who register or take money also get filters (days,
 * paid or not, amount, order), open and set to today when the page opens (owner, 2026-12-17). While the search box
 * is empty and a filter is set, the page lists the matching visits; typing searches all patients, so a returning
 * patient is always found.
 */
export function PatientsPage() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const canCreate = can("PATIENT_EDIT");
  // Unpaid visits are Reception and Cashier business (the server refuses the list to anyone else).
  const canFilter = can("VISIT_CREATE") || can("PAYMENT_ACCEPT");
  const [text, setText] = React.useState("");
  const [q, setQ] = React.useState("");
  const [page, setPage] = React.useState(0);
  const [active, setActive] = React.useState(0);
  const [creating, setCreating] = React.useState(false);
  const [filters, setFilters] = React.useState<VisitFilters>(() => ({ ...NO_FILTERS, ...preset("today", todayInTashkent()) }));
  const [showFilters, setShowFilters] = React.useState(true);
  const byVisits = canFilter && filtersOn(filters) && !q;

  const patients = usePatients({ q: q || undefined, page });
  const visits = useVisitSearch(searchOf(filters, "", page), byVisits);
  // Patients registered on the chosen days, visit or not (owner, 2026-12-19: "registered today" must show today).
  // Only with dates alone: payment and amount filters are about visits.
  const byRegistration = byVisits && Boolean(filters.from || filters.to) && !filters.payment && filters.minAmount == null && filters.maxAmount == null;
  const registered = usePatients({ page: 0, registeredFrom: filters.from || undefined, registeredTo: filters.to || undefined }, byRegistration);
  // Registrations without a visit are listed with the first page of visits.
  const registeredItems = byRegistration && page === 0 ? (registered.data?.items ?? []) : [];
  const current = byVisits ? visits : patients;
  const patientItems = patients.data?.items ?? [];
  const visitItems = visits.data?.items ?? [];
  const groups = byVisits ? groupByPatient(visitItems, registeredItems, filters.sort) : [];
  const count = byVisits ? groups.length : patientItems.length;

  React.useEffect(() => {
    const id = setTimeout(() => {
      setQ(text.trim());
      setPage(0);
      setActive(0);
    }, 200);
    return () => clearTimeout(id);
  }, [text]);

  const changeFilters = (patch: Partial<VisitFilters>) => {
    setFilters((f) => ({ ...f, ...patch }));
    setPage(0);
    setActive(0);
  };

  React.useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "F2" && canCreate) {
        e.preventDefault();
        setCreating(true);
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [canCreate]);

  const open = (i: number) => {
    const id = byVisits ? groups[i]?.patient?.id : patientItems[i]?.id;
    if (id) navigate(`/patients/${id}`);
    return Boolean(id);
  };

  const onSearchKey = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === "ArrowDown") {
      e.preventDefault();
      setActive((a) => Math.min(a + 1, count - 1));
    } else if (e.key === "ArrowUp") {
      e.preventDefault();
      setActive((a) => Math.max(a - 1, 0));
    } else if (e.key === "Enter") {
      if (!open(active) && !byVisits && canCreate && text.trim()) setCreating(true);
    } else if (e.key === "Escape") {
      setText("");
    }
  };

  return (
    <>
      <PageHeader
        title={t("patients.title")}
        actions={
          canCreate && (
            <Button size="lg" onClick={() => setCreating(true)}>
              <Plus /> {t("patients.new")} <kbd className="ml-1 rounded bg-white/20 px-1.5 text-xs">F2</kbd>
            </Button>
          )
        }
      />
      <div className="mb-2 flex gap-2">
        <div className="relative flex-1">
          <Search className="pointer-events-none absolute left-4 top-1/2 size-5 -translate-y-1/2 text-muted-foreground" aria-hidden />
          <Input
            autoFocus
            type="search"
            value={text}
            onChange={(e) => setText(e.target.value)}
            onKeyDown={onSearchKey}
            placeholder={t("patients.searchPlaceholder")}
            aria-label={t("common.search")}
            className="h-14 rounded-xl pl-12 text-lg shadow-sm"
          />
        </div>
        {canFilter && (
          <Button
            variant={showFilters || byVisits ? "primary" : "secondary"}
            className="h-14 rounded-xl px-5"
            aria-expanded={showFilters}
            onClick={() => setShowFilters((s) => !s)}
          >
            <SlidersHorizontal /> {t("patients.filters.title")}
          </Button>
        )}
      </div>
      <p className="mb-3 text-xs text-muted-foreground">{t("patients.searchHint")}</p>

      {canFilter && showFilters && <FilterBar filters={filters} onChange={changeFilters} onClear={() => changeFilters(NO_FILTERS)} />}

      <Card>
        {current.isPending ? (
          <Spinner />
        ) : current.error ? (
          <ErrorState error={current.error} onRetry={() => void current.refetch()} />
        ) : byVisits ? (
          groups.length === 0 ? (
            <EmptyState text={t("patients.filters.empty")} />
          ) : (
            <>
              <div className="px-5 pt-4 text-xs font-semibold uppercase tracking-wide text-muted-foreground">
                {t("patients.filters.found", { count: groups.length, visits: visits.data?.totalItems ?? visitItems.length })}
              </div>
              <ul className={cn("divide-y divide-border p-2", (visits.isFetching || registered.isFetching) && "opacity-70")} role="listbox" aria-label={t("patients.title")}>
                {groups.map((g, i) => (
                  <PatientVisitsRow key={g.key} group={g} selected={i === active} onHover={() => setActive(i)} onOpen={() => open(i)} />
                ))}
              </ul>
              <Pagination page={page} totalPages={visits.data?.totalPages ?? 1} onPage={setPage} />
            </>
          )
        ) : patientItems.length === 0 ? (
          <EmptyState text={t("patients.empty")} action={canCreate ? <p className="text-sm">{t("patients.emptyHint")}</p> : undefined} />
        ) : (
          <>
            {!q && <div className="px-5 pt-4 text-xs font-semibold uppercase tracking-wide text-muted-foreground">{t("patients.recent")}</div>}
            <ul className={cn("divide-y divide-border p-2", patients.isFetching && "opacity-70")} role="listbox" aria-label={t("patients.title")}>
              {patientItems.map((p, i) => (
                <li key={p.id} role="option" aria-selected={i === active}>
                  <PatientRow patient={p} selected={i === active} onHover={() => setActive(i)} onOpen={() => navigate(`/patients/${p.id}`)} />
                </li>
              ))}
            </ul>
            <Pagination page={page} totalPages={patients.data?.totalPages ?? 1} onPage={setPage} />
          </>
        )}
      </Card>
      <PatientDialog open={creating} onOpenChange={setCreating} initialSearch={q} />
    </>
  );
}

/** One patient: name, birth date and age, phone; card number and the day the card was opened (registration). */
function PatientRow({ patient: p, selected, onHover, onOpen }: { patient: Patient; selected: boolean; onHover: () => void; onOpen: () => void }) {
  const { t } = useTranslation();
  return (
    <button
      type="button"
      onMouseEnter={onHover}
      onClick={onOpen}
      className={cn("flex w-full items-center gap-4 rounded-lg px-4 py-3 text-left transition-colors", selected ? "bg-primary/10" : "hover:bg-muted")}
    >
      <div className={cn("flex size-11 shrink-0 items-center justify-center rounded-full", p.gender === "FEMALE" ? "bg-rose-100 text-rose-700" : "bg-sky-100 text-sky-700")}>
        <UserRound className="size-5" aria-hidden />
      </div>
      <div className="min-w-0 flex-1">
        <div className="truncate text-base font-medium">{p.fullName}</div>
        <div className="text-sm text-muted-foreground">
          {formatDate(p.birthDate)} · {t("patients.age", { count: ageOn(p.birthDate) })} · {formatPhone(p.phone)}
        </div>
      </div>
      <div className="text-right text-sm text-muted-foreground">
        <div>
          {t("patients.card")} <span className="font-mono font-semibold text-foreground">{p.cardNo}</span>
        </div>
        <div className="text-xs">{t("patients.registeredOn", { date: formatDateTime(p.createdAt) })}</div>
      </div>
    </button>
  );
}

function FilterBar({ filters, onChange, onClear }: { filters: VisitFilters; onChange: (p: Partial<VisitFilters>) => void; onClear: () => void }) {
  const { t } = useTranslation();
  const today = todayInTashkent();
  const label = "mb-1 block text-xs font-medium text-muted-foreground";
  return (
    <Card className="mb-4 space-y-3 p-4">
      <div className="flex flex-wrap items-center gap-2">
        {(["today", "week", "month"] as const).map((k) => {
          const range = preset(k, today);
          const on = filters.from === range.from && filters.to === range.to;
          return (
            <button
              key={k}
              type="button"
              onClick={() => onChange(on ? { from: "", to: "" } : range)}
              className={cn(
                "rounded-full border px-3 py-1 text-sm font-medium",
                on ? "border-primary bg-primary text-primary-foreground" : "border-border hover:bg-muted",
              )}
            >
              {t(`patients.filters.${k}`)}
            </button>
          );
        })}
        {filtersOn(filters) && (
          <Button variant="ghost" size="sm" className="ml-auto" onClick={onClear}>
            <X /> {t("patients.filters.clear")}
          </Button>
        )}
      </div>
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-6">
        <label className="text-sm">
          <span className={label}>{t("patients.filters.from")}</span>
          <Input type="date" value={filters.from} max={filters.to || undefined} onChange={(e) => onChange({ from: e.target.value })} />
        </label>
        <label className="text-sm">
          <span className={label}>{t("patients.filters.to")}</span>
          <Input type="date" value={filters.to} min={filters.from || undefined} onChange={(e) => onChange({ to: e.target.value })} />
        </label>
        <label className="text-sm">
          <span className={label}>{t("patients.filters.payment")}</span>
          <Select value={filters.payment} onChange={(e) => onChange({ payment: e.target.value as VisitFilters["payment"] })}>
            <option value="">{t("patients.filters.paymentAll")}</option>
            <option value="PAID">{t("patients.filters.paymentPaid")}</option>
            <option value="UNPAID">{t("patients.filters.paymentUnpaid")}</option>
          </Select>
        </label>
        <label className="text-sm">
          <span className={label}>{t("patients.filters.minAmount")}</span>
          <MoneyInput value={filters.minAmount} onValueChange={(minAmount) => onChange({ minAmount })} suffix={t("common.sum")} />
        </label>
        <label className="text-sm">
          <span className={label}>{t("patients.filters.maxAmount")}</span>
          <MoneyInput value={filters.maxAmount} onValueChange={(maxAmount) => onChange({ maxAmount })} suffix={t("common.sum")} />
        </label>
        <label className="text-sm">
          <span className={label}>{t("patients.filters.sort")}</span>
          <Select value={filters.sort} onChange={(e) => onChange({ sort: e.target.value as VisitSort })}>
            {SORTS.map((s) => (
              <option key={s.value} value={s.value}>{t(`patients.filters.${s.key}`)}</option>
            ))}
          </Select>
        </label>
      </div>
    </Card>
  );
}

/** A patient of the filtered list: the card on top, each visit of those days inside (time, number, services, sum). */
function PatientVisitsRow({ group, selected, onHover, onOpen }: { group: PatientGroup; selected: boolean; onHover: () => void; onOpen: () => void }) {
  const { t } = useTranslation();
  const p = group.patient;
  const card = group.card;
  const total = group.visits.reduce((sum, v) => sum + v.total, 0);
  const unpaid = group.visits.reduce((sum, v) => sum + v.unpaid, 0);
  return (
    <li role="option" aria-selected={selected}>
      <button
        type="button"
        onMouseEnter={onHover}
        onClick={onOpen}
        disabled={!p}
        className={cn("w-full rounded-lg px-4 py-3 text-left transition-colors", selected ? "bg-primary/10" : "hover:bg-muted")}
      >
        <div className="flex items-center gap-4">
          <div className={cn("flex size-11 shrink-0 items-center justify-center rounded-full", card?.gender === "FEMALE" ? "bg-rose-100 text-rose-700" : "bg-sky-100 text-sky-700")}>
            <UserRound className="size-5" aria-hidden />
          </div>
          <div className="min-w-0 flex-1">
            <div className="truncate text-base font-medium">{p?.fullName ?? "—"}</div>
            <div className="text-sm text-muted-foreground">
              {p ? `${t("patients.card")} ${p.cardNo} · ${formatPhone(p.phone)}` : ""}
              {card ? ` · ${t("patients.registeredOn", { date: formatDateTime(card.createdAt) })}` : ""}
            </div>
          </div>
          <div className="shrink-0 text-right">
            {group.visits.length === 0 ? (
              <span className="text-sm text-muted-foreground">{t("patients.filters.noVisit")}</span>
            ) : (
              <>
                <div className="font-semibold tabular-nums">
                  {formatAmount(total)} <span className="text-xs font-normal text-muted-foreground">{t("common.sum")}</span>
                </div>
                {total > 0 &&
                  (unpaid > 0 ? (
                    <Badge tone="red">{t("patients.filters.unpaid", { amount: formatAmount(unpaid) })}</Badge>
                  ) : (
                    <Badge tone="green">{t("patients.filters.paid")}</Badge>
                  ))}
              </>
            )}
          </div>
        </div>
        {group.visits.length > 0 && (
          <ul className="ml-[3.75rem] mt-2 space-y-1 border-l-2 border-border pl-3 text-sm">
            {group.visits.map((v) => (
              <li key={v.id} className="flex items-baseline gap-3">
                <span className="w-32 shrink-0 tabular-nums text-muted-foreground">{formatDateTime(v.createdAt)}</span>
                <span className="shrink-0 text-xs text-muted-foreground">{t("patients.filters.visitNo", { no: v.visitNo })}</span>
                <span className="min-w-0 flex-1 truncate">{v.services.length > 0 ? v.services.join(", ") : t("patients.filters.nothing")}</span>
                <span className={cn("shrink-0 tabular-nums", v.unpaid > 0 && "font-semibold text-red-700")}>
                  {formatAmount(v.total)} {t("common.sum")}
                </span>
              </li>
            ))}
          </ul>
        )}
      </button>
    </li>
  );
}
