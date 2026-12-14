import { Search, UserRound } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { usePatients } from "@/api/hooks";

export type PickedPatient = { id: string; fullName: string };

/** Search a patient by name, card or phone and pick one; the choice can be changed. */
export function PatientPicker({ value, onChange }: { value: PickedPatient | null; onChange: (p: PickedPatient | null) => void }) {
  const { t } = useTranslation();
  const [text, setText] = React.useState("");
  const search = usePatients({ q: text.trim() || undefined, page: 0 });
  if (value) {
    return (
      <div className="flex items-center gap-2 rounded-lg bg-muted px-3 py-2">
        <UserRound className="size-4" aria-hidden /> <span className="flex-1 font-medium">{value.fullName}</span>
        <Button size="sm" variant="ghost" onClick={() => onChange(null)}>{t("common.edit")}</Button>
      </div>
    );
  }
  return (
    <div>
      <div className="relative">
        <Search className="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" aria-hidden />
        <Input autoFocus type="search" aria-label={t("patients.searchPlaceholder")} value={text} onChange={(e) => setText(e.target.value)} placeholder={t("patients.searchPlaceholder")} className="pl-9" />
      </div>
      <ul className="mt-2 max-h-48 overflow-y-auto rounded-lg border border-border">
        {(search.data?.items ?? []).slice(0, 8).map((p) => (
          <li key={p.id}>
            <button type="button" onClick={() => onChange({ id: p.id, fullName: p.fullName })} className="w-full px-3 py-2 text-left text-sm hover:bg-muted">
              {p.fullName} <span className="text-muted-foreground">· {t("patients.card")} {p.cardNo}</span>
            </button>
          </li>
        ))}
      </ul>
    </div>
  );
}
