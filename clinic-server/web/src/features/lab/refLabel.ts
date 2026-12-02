import type { TFunction } from "i18next";
import type { FormRow, ReferenceRange } from "@/api/types";
import { decimalComma } from "./flags";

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

const num = (n: number) => decimalComma(String(n));

/** One norm as printed: "130–160", "≤ 5,7", or the lab's own text ("manfiy"). */
export function normText(r: Pick<ReferenceRange, "low" | "high" | "text">): string {
  if (r.text) return r.text;
  if (r.low != null && r.high != null) return `${num(r.low)}–${num(r.high)}`;
  if (r.high != null) return `≤ ${num(r.high)}`;
  if (r.low != null) return `≥ ${num(r.low)}`;
  return "";
}

/** A norm with whom it is for: "Erkak 130–160"; the general norm alone: "4–9". */
export function labelledNorm(r: ReferenceRange, t: TFunction): string {
  const who = refLabel(r, t);
  return who ? `${who} ${normText(r)}` : normText(r);
}

/** Every normal range of a row, as the lab's paper forms print them: "Erkak 130–160; Ayol 120–140". */
export function allNorms(row: FormRow, t: TFunction): string {
  if (row.kind === "POS_NEG") return t(row.normalPositive ? "lab.positive" : "lab.negative");
  if (row.kind === "CHOICE") return row.options.filter((o) => o.normal).map((o) => o.label).join(", ");
  return row.ranges.filter((r) => r.kind === "NORMAL").map((r) => labelledNorm(r, t)).join("; ");
}
