import type { ServiceDepartment, ServiceGroup } from "@/api/types";

/**
 * Price list departments (owner, 2026-12-17): consultations and the laboratory are built in, the Admin adds others
 * (Fizioterapiya, UZI, ...); groups in none are "other services". A department is named by a key: CONSULTATION, LAB,
 * OTHER, or the id of the Admin's department.
 */
export const CONSULTATION = "CONSULTATION";
export const LAB = "LAB";
export const OTHER = "OTHER";

export type Department = { key: string; label: string; department?: ServiceDepartment };

export function departmentOf(g: Pick<ServiceGroup, "area" | "departmentId">): string {
  if (g.area === "DEPARTMENT" && g.departmentId) return g.departmentId;
  return g.area === "LAB" || g.area === "CONSULTATION" ? g.area : OTHER;
}

/**
 * Consultations, the laboratory, the Admin's departments in their order, then "other services" when some group is in
 * none (or always, with [alwaysOther], so the Admin can find it).
 */
export function departmentsList(
  own: ServiceDepartment[],
  groups: Pick<ServiceGroup, "area" | "departmentId">[],
  t: (key: string) => string,
  alwaysOther = false,
): Department[] {
  const list: Department[] = [
    { key: CONSULTATION, label: t("catalog.dept.CONSULTATION") },
    { key: LAB, label: t("catalog.dept.LAB") },
    ...own.map((d) => ({ key: d.id, label: d.name, department: d })),
  ];
  if (alwaysOther || groups.some((g) => departmentOf(g) === OTHER)) list.push({ key: OTHER, label: t("catalog.dept.OTHER") });
  return list;
}

/** What a group request says for a department key. */
export function placementOf(key: string): { area?: "LAB" | "CONSULTATION" | "DEPARTMENT"; departmentId?: string; noDepartment: boolean } {
  if (key === LAB || key === CONSULTATION) return { area: key, noDepartment: false };
  if (key === OTHER) return { noDepartment: true };
  return { area: "DEPARTMENT", departmentId: key, noDepartment: false };
}
