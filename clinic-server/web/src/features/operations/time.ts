import { TIME_ZONE } from "@medclinic/web-ui/lib/format";

/** Tashkent has no daylight saving: local wall time is always UTC+05:00. */
const OFFSET = "+05:00";

/** "2026-12-08" + "09:30" in Tashkent → ISO instant. */
export function toInstant(date: string, time: string): string {
  return new Date(`${date}T${time}:00${OFFSET}`).toISOString();
}

/** The Tashkent calendar day of an instant: "2026-12-08". */
export function dayOf(iso: string): string {
  return new Intl.DateTimeFormat("en-CA", { timeZone: TIME_ZONE, year: "numeric", month: "2-digit", day: "2-digit" }).format(new Date(iso));
}

/** The Tashkent wall time of an instant: "09:30". */
export function timeOf(iso: string): string {
  return new Intl.DateTimeFormat("en-GB", { timeZone: TIME_ZONE, hour: "2-digit", minute: "2-digit", hourCycle: "h23" }).format(new Date(iso));
}

/** An ISO day shifted by [days]. */
export function addDays(day: string, days: number): string {
  const d = new Date(`${day}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}

/** The end of a planned operation. */
export function endOf(plannedAt: string, durationMin: number): string {
  return new Date(new Date(plannedAt).getTime() + durationMin * 60_000).toISOString();
}
