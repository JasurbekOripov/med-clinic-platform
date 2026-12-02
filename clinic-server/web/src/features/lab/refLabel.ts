import type { TFunction } from "i18next";
import type { ReferenceRange } from "@/api/types";

type Age = NonNullable<ReferenceRange["ageFrom"]>;

/** Whom a norm is for, as the lab's paper form says it: "Erkak", "Ayol · Homiladorlik, 2-trimestr", "1–14 yil". */
export function refLabel(r: ReferenceRange | null | undefined, t: TFunction): string {
  if (!r) return "";
  const parts: string[] = [];
  if (r.sex !== "ANY") parts.push(t(`gender.${r.sex}`));
  const age = ageText(r.ageFrom ?? null, r.ageTo ?? null, t);
  if (age) parts.push(age);
  if (r.state !== "NONE") parts.push(r.state === "CUSTOM" ? r.customState ?? "" : t(`lab.stateName.${r.state}`));
  return parts.join(" · ");
}

function ageText(from: Age | null, to: Age | null, t: TFunction): string {
  const unit = (a: Age) => t(`lab.${a.unit.toLowerCase()}`);
  if (from && to) return from.unit === to.unit ? `${from.value}–${to.value} ${unit(to)}` : `${from.value} ${unit(from)} – ${to.value} ${unit(to)}`;
  if (from) return `≥ ${from.value} ${unit(from)}`;
  if (to) return `< ${to.value} ${unit(to)}`;
  return "";
}
