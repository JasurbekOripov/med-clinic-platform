import type { PaymentState, VisitSearch, VisitSort } from "@/api/types";

/** The filter bar of the patients page; empty fields are "any". */
export type VisitFilters = {
  from: string;
  to: string;
  payment: PaymentState | "";
  minAmount: number | null;
  maxAmount: number | null;
  sort: VisitSort;
};

export const NO_FILTERS: VisitFilters = { from: "", to: "", payment: "", minAmount: null, maxAmount: null, sort: "NEWEST" };

/** Any filter set (a sort order counts too): the page then lists visits instead of patients. */
export function filtersOn(f: VisitFilters): boolean {
  return Boolean(f.from || f.to || f.payment || f.minAmount != null || f.maxAmount != null || f.sort !== "NEWEST");
}

export function searchOf(f: VisitFilters, q: string, page: number): VisitSearch {
  return {
    q: q || undefined,
    from: f.from || undefined,
    to: f.to || undefined,
    payment: f.payment || undefined,
    minAmount: f.minAmount ?? undefined,
    maxAmount: f.maxAmount ?? undefined,
    sort: f.sort,
    page,
  };
}

/** Quick ranges from [today] (YYYY-MM-DD, Tashkent): today, the last 7 days, this month so far. */
export function preset(kind: "today" | "week" | "month", today: string): Pick<VisitFilters, "from" | "to"> {
  if (kind === "today") return { from: today, to: today };
  if (kind === "month") return { from: `${today.slice(0, 7)}-01`, to: today };
  const [y, m, d] = today.split("-").map(Number);
  const start = new Date(Date.UTC(y ?? 2000, (m ?? 1) - 1, (d ?? 1) - 6));
  return { from: start.toISOString().slice(0, 10), to: today };
}
