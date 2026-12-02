import { Plus, X } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Input } from "@medclinic/web-ui/components/ui/input";
import { useRecentPrescriptions } from "@/api/hooks";
import type { Prescription } from "@/api/types";

/** A prescription line being edited; [key] is local only (React list identity) and never sent. */
export type RxLine = Prescription & { key: string };

let seq = 0;
export const rxLine = (p: Partial<Prescription> = {}): RxLine => ({ key: `rx${++seq}`, name: "", dose: null, frequency: null, days: null, note: null, ...p });
export const toPrescriptions = (lines: RxLine[]): Prescription[] =>
  lines.filter((l) => l.name.trim() || l.dose || l.frequency || l.days || l.note).map(({ key: _key, ...p }) => p);

/**
 * Naznacheniya as rows: medicine · dose · how often · days · note. Typing a medicine the doctor prescribed before
 * offers it, and choosing it fills the rest of the line as it was last time (still editable).
 */
export function PrescriptionsEditor({ lines, onChange, errors }: { lines: RxLine[]; onChange: (l: RxLine[]) => void; errors: Record<string, string> }) {
  const { t } = useTranslation();
  const [typing, setTyping] = React.useState("");
  const [query, setQuery] = React.useState("");
  React.useEffect(() => {
    const timer = setTimeout(() => setQuery(typing.trim()), 250);
    return () => clearTimeout(timer);
  }, [typing]);
  const recent = useRecentPrescriptions(query);
  const listId = React.useId();
  const freqId = React.useId();

  const set = (i: number, patch: Partial<RxLine>) => onChange(lines.map((l, j) => (j === i ? { ...l, ...patch } : l)));
  const onName = (i: number, name: string) => {
    setTyping(name);
    const known = recent.data?.find((r) => r.name === name);
    const line = lines[i]!;
    // Fill from the last use only into empty fields: never overwrite what the doctor already typed.
    if (known) set(i, { name, dose: line.dose || known.dose, frequency: line.frequency || known.frequency, days: line.days ?? known.days, note: line.note || known.note });
    else set(i, { name });
  };

  return (
    <section className="space-y-2">
      <div className="flex items-baseline justify-between gap-3">
        <h3 className="text-sm font-semibold">{t("conclusions.prescriptions")}</h3>
        <span className="text-xs text-muted-foreground">{t("conclusions.prescriptionsHint")}</span>
      </div>
      <datalist id={listId}>{(recent.data ?? []).map((r) => <option key={r.name} value={r.name} />)}</datalist>
      <datalist id={freqId}>
        {["freq1", "freq2", "freq3", "freqNeeded"].map((k) => <option key={k} value={t(`conclusions.${k}`)} />)}
      </datalist>
      {lines.length > 0 && (
        <div className="overflow-x-auto rounded-lg border border-border">
          <table className="w-full min-w-[720px] text-sm">
            <thead className="bg-muted/50 text-left text-xs uppercase tracking-wide text-muted-foreground">
              <tr>
                <th className="w-8 px-2 py-1.5">#</th>
                <th className="px-1 py-1.5">{t("conclusions.rxName")}</th>
                <th className="w-32 px-1 py-1.5">{t("conclusions.rxDose")}</th>
                <th className="w-40 px-1 py-1.5">{t("conclusions.rxFrequency")}</th>
                <th className="w-20 px-1 py-1.5">{t("conclusions.rxDays")}</th>
                <th className="w-40 px-1 py-1.5">{t("conclusions.rxNote")}</th>
                <th className="w-10" />
              </tr>
            </thead>
            <tbody className="divide-y divide-border">
              {lines.map((l, i) => {
                const at = `prescriptions[${i}]`;
                const error = errors[`${at}.name`] ?? errors[`${at}.days`] ?? errors[`${at}.dose`] ?? errors[`${at}.frequency`] ?? errors[`${at}.note`];
                return (
                  <tr key={l.key} className="align-top">
                    <td className="px-2 py-1.5 pt-3 text-muted-foreground tabular-nums">{i + 1}</td>
                    <td className="px-1 py-1">
                      <Input
                        aria-label={t("conclusions.rxName")}
                        list={listId}
                        value={l.name}
                        maxLength={200}
                        onFocus={() => setTyping(l.name)}
                        onChange={(e) => onName(i, e.target.value)}
                        aria-invalid={errors[`${at}.name`] ? true : undefined}
                        className="h-9 font-medium"
                      />
                      {error && <p className="mt-1 text-xs font-medium text-danger">{error}</p>}
                    </td>
                    <td className="px-1 py-1">
                      <Input aria-label={t("conclusions.rxDose")} value={l.dose ?? ""} maxLength={100} onChange={(e) => set(i, { dose: e.target.value || null })} className="h-9" />
                    </td>
                    <td className="px-1 py-1">
                      <Input aria-label={t("conclusions.rxFrequency")} list={freqId} value={l.frequency ?? ""} maxLength={100} onChange={(e) => set(i, { frequency: e.target.value || null })} className="h-9" />
                    </td>
                    <td className="px-1 py-1">
                      <Input
                        aria-label={t("conclusions.rxDays")}
                        inputMode="numeric"
                        value={l.days ?? ""}
                        onChange={(e) => {
                          const digits = e.target.value.replace(/\D/g, "").slice(0, 3);
                          set(i, { days: digits === "" ? null : Number(digits) });
                        }}
                        className="h-9 text-right tabular-nums"
                      />
                    </td>
                    <td className="px-1 py-1">
                      <Input aria-label={t("conclusions.rxNote")} value={l.note ?? ""} maxLength={200} onChange={(e) => set(i, { note: e.target.value || null })} className="h-9" />
                    </td>
                    <td className="px-1 py-1">
                      <Button type="button" size="icon" variant="ghost" aria-label={t("common.remove")} onClick={() => onChange(lines.filter((_, j) => j !== i))}><X /></Button>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
      {lines.length < 30 && (
        <Button type="button" size="sm" variant="secondary" onClick={() => onChange([...lines, rxLine()])}><Plus /> {t("conclusions.addPrescription")}</Button>
      )}
    </section>
  );
}
