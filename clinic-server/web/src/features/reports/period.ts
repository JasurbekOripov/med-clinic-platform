/** Report periods in Tashkent calendar days (ISO `yyyy-MM-dd`), computed from "today" so tests can fix it. */
export type PresetKey = "today" | "yesterday" | "week" | "month" | "lastMonth";

const iso = (d: Date) => d.toISOString().slice(0, 10);

function parse(day: string): Date {
  return new Date(`${day}T00:00:00Z`);
}

export function preset(key: PresetKey, today: string): { from: string; to: string } {
  const t = parse(today);
  const shift = (days: number) => iso(new Date(t.getTime() + days * 86_400_000));
  switch (key) {
    case "today":
      return { from: today, to: today };
    case "yesterday":
      return { from: shift(-1), to: shift(-1) };
    case "week": {
      // Monday-based week, as in Uzbekistan.
      const dow = (t.getUTCDay() + 6) % 7;
      return { from: shift(-dow), to: today };
    }
    case "month":
      return { from: iso(new Date(Date.UTC(t.getUTCFullYear(), t.getUTCMonth(), 1))), to: today };
    case "lastMonth": {
      const first = new Date(Date.UTC(t.getUTCFullYear(), t.getUTCMonth() - 1, 1));
      const last = new Date(Date.UTC(t.getUTCFullYear(), t.getUTCMonth(), 0));
      return { from: iso(first), to: iso(last) };
    }
  }
}
