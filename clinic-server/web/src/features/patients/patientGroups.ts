import type { Patient, VisitListItem, VisitSort } from "@/api/types";

/** What the patients list shows of a patient: the card only, no visit details. */
export type PatientCard = Pick<Patient, "id" | "fullName" | "birthDate" | "phone" | "cardNo"> & { gender: string; registeredAt: string };

const fromVisit = (p: NonNullable<VisitListItem["patient"]>): PatientCard => ({
  id: p.id, fullName: p.fullName, birthDate: p.birthDate, phone: p.phone, cardNo: p.cardNo, gender: p.gender, registeredAt: p.registeredAt,
});
const fromPatient = (p: Patient): PatientCard => ({
  id: p.id, fullName: p.fullName, birthDate: p.birthDate, phone: p.phone, cardNo: p.cardNo, gender: p.gender, registeredAt: p.createdAt,
});

/**
 * The patients page with a date filter is a plain list of patients (owner, 2026-12-19: "patient data only, not the
 * visits"): each patient once, who either came on those days (a visit matching the filters) or registered then.
 * Newest/oldest order by the patient's latest/earliest event; amount orders keep the visits' order, registrations
 * without a visit last.
 */
export function patientsOf(visits: readonly VisitListItem[], registered: readonly Patient[], sort: VisitSort): PatientCard[] {
  const seen = new Map<string, { card: PatientCard; first: string; last: string }>();
  const note = (card: PatientCard, at: string) => {
    const e = seen.get(card.id);
    if (!e) seen.set(card.id, { card, first: at, last: at });
    else {
      if (at < e.first) e.first = at;
      if (at > e.last) e.last = at;
    }
  };
  for (const v of visits) if (v.patient) note(fromVisit(v.patient), v.createdAt);
  for (const p of registered) note(fromPatient(p), p.createdAt);
  const list = [...seen.values()];
  if (sort === "NEWEST") list.sort((a, b) => b.last.localeCompare(a.last));
  if (sort === "OLDEST") list.sort((a, b) => a.first.localeCompare(b.first));
  return list.map((e) => e.card);
}
