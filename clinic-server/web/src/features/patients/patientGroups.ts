import type { Patient, VisitListItem, VisitSort } from "@/api/types";

/** One patient of the filtered list with their visits of those days (none when only registered then). */
export type PatientGroup = {
  key: string;
  patient: { id: string; fullName: string; cardNo: number; phone: string } | null;
  /** The full card when the patient registered on those days (gender, birth date, registration time). */
  card: Patient | null;
  visits: VisitListItem[];
};

const latest = (g: PatientGroup) => [...g.visits.map((v) => v.createdAt), g.card?.createdAt ?? ""].sort().at(-1) ?? "";
const earliest = (g: PatientGroup) => [...g.visits.map((v) => v.createdAt), g.card?.createdAt ?? "9999"].sort()[0] ?? "";

/**
 * The patients page with a date filter is a list of patients, each with their visits inside (owner, 2026-12-19: "show
 * the patient list and the visits in it, as it used to be"): the visits of the filter grouped by patient, plus the
 * patients registered on those days who have no visit. Newest/oldest order by the patient's latest/earliest event;
 * amount orders keep the visits' order, registrations without a visit last.
 */
export function groupByPatient(visits: readonly VisitListItem[], registered: readonly Patient[], sort: VisitSort): PatientGroup[] {
  const groups = new Map<string, PatientGroup>();
  for (const v of visits) {
    const key = v.patient?.id ?? `visit:${v.id}`;
    const group = groups.get(key) ?? { key, patient: v.patient ?? null, card: null, visits: [] };
    group.visits.push(v);
    groups.set(key, group);
  }
  for (const p of registered) {
    const group = groups.get(p.id);
    if (group) group.card = p;
    else groups.set(p.id, { key: p.id, patient: { id: p.id, fullName: p.fullName, cardNo: p.cardNo, phone: p.phone }, card: p, visits: [] });
  }
  const list = [...groups.values()];
  if (sort === "NEWEST") return list.sort((a, b) => latest(b).localeCompare(latest(a)));
  if (sort === "OLDEST") return list.sort((a, b) => earliest(a).localeCompare(earliest(b)));
  return list;
}
