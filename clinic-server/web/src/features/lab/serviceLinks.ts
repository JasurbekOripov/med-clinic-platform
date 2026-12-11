import type { FormRow } from "@/api/types";

/** serviceId → the rows it fills; null = the whole form (a panel such as a complete blood count). */
export type Links = Map<string, string[] | null>;

/** Names compared loosely: case, spaces and Latin/Cyrillic look-alikes do not matter ("АЛТ" = "ALT"). */
export function normName(s: string): string {
  const lookalikes: Record<string, string> = { а: "a", в: "b", е: "e", к: "k", м: "m", н: "h", о: "o", р: "p", с: "c", т: "t", у: "y", х: "x", л: "l" };
  return s
    .toLowerCase()
    .replace(/[\s.\-–—()]+/g, "")
    .replace(/[авекмнорстухл]/g, (c) => lookalikes[c] ?? c);
}

/**
 * Links every value row to the not yet linked service with the same name (row "ALT" → service "ALT"), so a shared
 * form with dozens of separately priced tests is set up in one click. Services taken by another form are skipped.
 * Returns the new links and how many were added.
 */
export function matchByName(
  rows: FormRow[],
  services: { id: string; name: string }[],
  links: Links,
  takenElsewhere: (serviceId: string) => boolean,
): { links: Links; added: number } {
  const next: Links = new Map(links);
  const free = services.filter((s) => !next.has(s.id) && !takenElsewhere(s.id));
  let added = 0;
  for (const row of rows) {
    if (row.kind === "HEADER" || !row.name.trim()) continue;
    const key = normName(row.name);
    const match = free.find((s) => !next.has(s.id) && normName(s.name) === key);
    if (!match) continue;
    next.set(match.id, [row.id]);
    added++;
  }
  return { links: next, added };
}

/** Rows removed from the form leave the services that pointed at them; an emptied choice is kept so the server flags it. */
export function pruneLinks(links: Links, rows: FormRow[]): Links {
  const valueRows = new Set(rows.filter((r) => r.kind !== "HEADER").map((r) => r.id));
  let changed = false;
  const next: Links = new Map();
  for (const [id, chosen] of links) {
    const kept = chosen === null ? null : chosen.filter((r) => valueRows.has(r));
    if (kept !== null && kept.length !== chosen?.length) changed = true;
    next.set(id, kept);
  }
  return changed ? next : links;
}
