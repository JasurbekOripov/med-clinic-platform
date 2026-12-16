import { ArrowDown, ArrowLeft, ArrowUp, ClipboardPaste, Columns3, Plus, Trash2, X } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import { FormError, PageHeader } from "@medclinic/web-ui/components/Common";
import { Field } from "@medclinic/web-ui/components/Field";
import { Button } from "@medclinic/web-ui/components/ui/button";
import { Card } from "@medclinic/web-ui/components/ui/card";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogTitle } from "@medclinic/web-ui/components/ui/dialog";
import { Input, MoneyInput, Select, Textarea } from "@medclinic/web-ui/components/ui/input";
import { fieldErrors } from "@medclinic/web-ui/lib/errors";
import { cn } from "@medclinic/web-ui/lib/utils";
import { useLabPrices, useLabSections, useLabTemplateMutations, useLabTemplates, useLabTubes, useServiceGroups, useServices } from "@/api/hooks";
import type { FormColumn, FormRow, LabTemplate, PhysioState, ReferenceRange, RowKind } from "@/api/types";
import { usePermissions } from "@/features/auth/permissions";
import { type Pricing, pricesRequest, pricingOf, totalOf } from "./pricing";
import { decimalsOf, formatRangeText, newRange, parseDecimal, parsePastedRows } from "./rangeText";
import { refLabel } from "./refLabel";
import { ServicePicker } from "./ServicePicker";
import { TubeDot } from "./TubeChip";
import { type Links, pruneLinks } from "./serviceLinks";
import { uuid } from "./uuid";

const EXTRA_KINDS: RowKind[] = ["HEADER", "CHOICE", "POS_NEG", "TEXT"];
const ALL_KINDS: RowKind[] = ["NUMBER", "CHOICE", "POS_NEG", "TEXT", "HEADER"];
/** A form with result columns holds text rows (one cell per column) and headings. */
const MULTI_KINDS: RowKind[] = ["TEXT", "HEADER"];
const STATES: PhysioState[] = ["NONE", "PREGNANCY_T1", "PREGNANCY_T2", "PREGNANCY_T3", "FOLLICULAR", "OVULATION", "LUTEAL", "POSTMENOPAUSE", "CUSTOM"];

function newRow(kind: RowKind): FormRow {
  return {
    id: uuid(),
    kind,
    name: "",
    unit: null,
    decimals: 0,
    options: [],
    normalPositive: false,
    ranges: kind === "NUMBER" ? [newRange()] : [],
    columnNorms: {},
  };
}

export type FormDraft = Pick<LabTemplate, "name" | "rows" | "columns" | "services" | "sectionId" | "tubeTypeId">;

/** A copy of [source] for "Copy form": new row ids, no services (a service can have only one form). */
export function copyOf(source: LabTemplate, suffix: string): FormDraft {
  return {
    name: `${source.name} ${suffix}`,
    sectionId: source.sectionId,
    tubeTypeId: source.tubeTypeId,
    services: [],
    rows: source.rows.map((r) => ({ ...r, id: uuid() })),
    columns: source.columns,
  };
}

type RangeTarget = { row: number; range: number };

/**
 * The lab's form editor, laid out like their paper form: indicator · unit · whom the norm is for · norm. One norm per
 * line; "+ norm" adds a line for women, children or pregnancy. Rows can be pasted from Excel. Nothing is prefilled:
 * every norm is the lab's own.
 */
export function LabFormEditor({
  template,
  initial,
  onClose,
}: {
  template?: LabTemplate;
  initial?: FormDraft;
  onClose: () => void;
}) {
  const { t } = useTranslation();
  const { save } = useLabTemplateMutations();
  const prices = useLabPrices();
  const { can } = usePermissions();
  const canPrice = can("LAB_PRICES_MANAGE") || can("PRICE_LIST_MANAGE");
  const all = useLabTemplates();
  const services = useServices();
  const groups = useServiceGroups();
  const source = template ?? initial;
  const [name, setName] = React.useState(source?.name ?? "");
  const [links, setLinks] = React.useState<Links>(() => new Map((source?.services ?? []).map((l) => [l.serviceId, l.rowIds ?? null])));
  const [rows, setRows] = React.useState<FormRow[]>(source?.rows ?? [newRow("NUMBER")]);
  const [columns, setColumns] = React.useState<FormColumn[]>(source?.columns ?? []);
  const [pricing, setPricing] = React.useState<Pricing>(() => pricingOf(template));
  // The form as last saved: if pricing fails after the form was saved, "Save" again updates it instead of adding a copy.
  const [saved, setSaved] = React.useState<LabTemplate | undefined>(template);
  // A deleted row leaves the services that filled it.
  React.useEffect(() => setLinks((l) => pruneLinks(l, rows)), [rows]);
  const [active, setActive] = React.useState(template?.active ?? true);
  const [sectionId, setSectionId] = React.useState<string | null>(template?.sectionId ?? initial?.sectionId ?? null);
  const [tubeTypeId, setTubeTypeId] = React.useState<string | null>(source?.tubeTypeId ?? null);
  const sections = useLabSections();
  const tubes = useLabTubes();
  const tube = (tubes.data ?? []).find((x) => x.id === tubeTypeId);
  const [editingWho, setEditingWho] = React.useState<RangeTarget | null>(null);
  const [pasting, setPasting] = React.useState(false);
  const errors = { ...fieldErrors(t, save.error), ...fieldErrors(t, prices.error) };
  const err = (path: string) => errors[path];

  const setRow = (i: number, patch: Partial<FormRow>) => setRows((rs) => rs.map((r, j) => (j === i ? { ...r, ...patch } : r)));
  const setRange = (i: number, j: number, patch: Partial<ReferenceRange>) =>
    setRows((rs) => rs.map((r, k) => (k === i ? { ...r, ranges: r.ranges.map((x, m) => (m === j ? { ...x, ...patch } : x)) } : r)));
  const move = (i: number, d: -1 | 1) =>
    setRows((rs) => {
      const j = i + d;
      if (j < 0 || j >= rs.length) return rs;
      const next = [...rs];
      [next[i], next[j]] = [next[j]!, next[i]!];
      return next;
    });
  const addRow = (kind: RowKind) => setRows((rs) => [...rs.filter((r) => !isBlank(r)), newRow(kind)]);

  const takenBy = new Map((all.data ?? []).filter((x) => x.id !== template?.id).flatMap((x) => x.services.map((s) => [s.serviceId, x.name] as const)));
  const groupName = new Map((groups.data ?? []).map((g) => [g.id, g.name]));
  const labServices = (services.data ?? [])
    .filter((s) => !s.perDoctor && (s.active || links.has(s.id)))
    .map((s) => ({ id: s.id, name: s.name, groupName: groupName.get(s.groupId) }));

  // A norm line left without numbers or text says nothing: drop it instead of storing an empty norm.
  // Saving is two steps: the form (LAB_TEMPLATES_MANAGE), then its prices (LAB_PRICES_MANAGE), which make the services.
  const submit = () => {
    prices.reset();
    save.mutate(
      {
        id: saved?.id,
        body: {
          name,
          sectionId,
          tubeTypeId,
          services: [...links].map(([serviceId, rowIds]) => ({ serviceId, rowIds })),
          // Results keep at least the norm's decimals (0,240 with a 0,108–0,282 norm), never fewer than set before.
          rows: rows.map((r) => {
            const ranges = r.ranges.filter(hasNorm);
            return { ...r, ranges, decimals: r.kind === "NUMBER" ? Math.max(r.decimals, decimalsOf(ranges)) : r.decimals };
          }),
          columns,
          active,
          version: saved?.version,
        },
      },
      {
        onSuccess: (form) => {
          setSaved(form);
          const done = () => { toast.success(t("common.saved")); onClose(); };
          // Priced before this save: a new form comes back already sold as a whole (price 0), which is not a price the lab set.
          const request = canPrice ? pricesRequest(pricing, rows, saved?.priceMode != null, form.version) : null;
          if (request) prices.mutate({ id: form.id, body: request }, { onSuccess: (priced) => { setSaved(priced); done(); } });
          else done();
        },
      },
    );
  };
  const busy = save.isPending || prices.isPending;
  const sectionName = (sections.data ?? []).find((s) => s.id === sectionId)?.name;
  const setRowPrice = (rowId: string, price: number | null) => setPricing((p) => ({ ...p, rowPrices: { ...p.rowPrices, [rowId]: price } }));
  const priceCell = (row: FormRow) =>
    pricing.mode === "ROWS" ? (
      <td className="px-2 py-2">
        <MoneyInput
          aria-label={`${row.name} — ${t("lab.price")}`}
          value={pricing.rowPrices[row.id] ?? null}
          disabled={!canPrice}
          onValueChange={(v) => setRowPrice(row.id, v)}
          className="h-9 w-32 text-right"
        />
        {err(`rowPrices.${row.id}`) && <p className="mt-1 text-xs font-medium text-danger">{err(`rowPrices.${row.id}`)}</p>}
      </td>
    ) : null;
  // A form with columns holds text rows only: turning columns on makes the other rows text rows.
  const setColumnsOn = (on: boolean) => {
    if (!on) return setColumns([]);
    setColumns([{ id: uuid(), name: "" }, { id: uuid(), name: "" }]);
    setRows((rs) => rs.map((r) => (r.kind === "HEADER" || r.kind === "TEXT" ? r : { ...r, kind: "TEXT", ranges: [], options: [], normalText: null })));
  };
  const multi = columns.length > 0;

  const rangeError = (i: number, j: number) => {
    const at = `rows[${i}].ranges[${j}]`;
    return err(at) ?? err(`${at}.high`) ?? err(`${at}.low`) ?? err(`${at}.ageTo`) ?? err(`${at}.ageFrom`) ?? err(`${at}.state`) ?? err(`${at}.customState`);
  };

  return (
    <>
      <button type="button" onClick={onClose} className="mb-4 inline-flex items-center gap-1 text-sm text-muted-foreground hover:text-foreground">
        <ArrowLeft className="size-4" /> {t("lab.forms")}
      </button>
      <PageHeader
        title={template ? t("lab.editForm") : t("lab.newForm")}
        subtitle={template ? t("lab.versionNote", { version: template.versionNo }) : t("lab.formHint")}
        actions={<Button size="lg" onClick={submit} disabled={busy}>{t("common.save")}</Button>}
      />
      <FormError error={save.error ?? prices.error} />

      <Card className="mb-5 grid gap-5 p-5 md:grid-cols-2">
        <div className="space-y-4">
          <Field label={t("lab.formName")} error={err("name")} hint={t("lab.formNameHint")}>
            <Input value={name} maxLength={200} onChange={(e) => setName(e.target.value)} />
          </Field>
          <Field label={t("lab.section")} error={err("sectionId")} hint={(sections.data ?? []).length === 0 ? t("lab.noSectionsHint") : undefined}>
            <Select value={sectionId ?? ""} onChange={(e) => setSectionId(e.target.value || null)}>
              <option value="">—</option>
              {(sections.data ?? []).filter((s) => s.active || s.id === sectionId).map((s) => <option key={s.id} value={s.id}>{s.name}</option>)}
            </Select>
          </Field>
          <Field label={t("lab.tube")} error={err("tubeTypeId")} hint={(tubes.data ?? []).length === 0 ? t("lab.noTubesHint") : t("lab.tubeHint")}>
            <div className="flex items-center gap-2">
              <TubeDot color={tube?.color} className="size-4" />
              <Select value={tubeTypeId ?? ""} onChange={(e) => setTubeTypeId(e.target.value || null)}>
                <option value="">—</option>
                {(tubes.data ?? []).filter((x) => x.active || x.id === tubeTypeId).map((x) => <option key={x.id} value={x.id}>{x.name}</option>)}
              </Select>
            </div>
          </Field>
          <label className="flex cursor-pointer items-center gap-3 text-sm">
            <input type="checkbox" className="size-4 accent-primary" checked={active} onChange={(e) => setActive(e.target.checked)} />
            {t("lab.activeLabel")}
          </label>
        </div>
        <PricingPanel
          pricing={pricing}
          onChange={setPricing}
          canPrice={canPrice}
          sectionName={sectionName}
          total={totalOf(pricing, rows)}
          error={err("formPrice") ?? err("mode") ?? (pricing.mode !== "LINKS" ? err("sectionId") : undefined)}
          links={<ServicePicker services={labServices} rows={rows} links={links} onChange={setLinks} takenBy={takenBy} errorAt={err} />}
        />
      </Card>

      <ColumnsCard columns={columns} onChange={setColumns} onToggle={setColumnsOn} errorAt={err} />

      {err("rows") && <p className="mb-3 text-sm font-medium text-danger">{err("rows")}</p>}
      <p className="mb-2 text-xs text-muted-foreground">{t("lab.typesHelp")}</p>
      <Card className="overflow-x-auto">
        <table className="w-full min-w-[1060px] text-sm">
          <thead className="bg-muted/50 text-left text-xs uppercase tracking-wide text-muted-foreground">
            <tr>
              <th className="w-10 px-3 py-2">#</th>
              <th className="min-w-44 px-2 py-2">{t("lab.indicator")}</th>
              <th className="w-52 px-2 py-2">{t("lab.resultType")}</th>
              <th className="w-28 px-2 py-2">{t("lab.unit")}</th>
              <th className="w-48 px-2 py-2">{t("lab.refFor")}</th>
              <th className="w-56 px-2 py-2">{t("lab.norm")}</th>
              {pricing.mode === "ROWS" && <th className="w-36 px-2 py-2">{t("lab.price")}</th>}
            <th className="w-28 px-2 py-2" />
            </tr>
          </thead>
          {rows.map((row, i) => {
            const nameError = err(`rows[${i}].name`);
            const tools = (
              <div className="flex justify-end">
                <Button size="icon" variant="ghost" aria-label={t("lab.moveUp")} onClick={() => move(i, -1)} disabled={i === 0}><ArrowUp /></Button>
                <Button size="icon" variant="ghost" aria-label={t("lab.moveDown")} onClick={() => move(i, 1)} disabled={i === rows.length - 1}><ArrowDown /></Button>
                <Button size="icon" variant="ghost" aria-label={t("common.delete")} onClick={() => setRows((rs) => rs.filter((_, j) => j !== i))}><Trash2 /></Button>
              </div>
            );
            const kindSelect = (
              <Select
                aria-label={t("lab.resultType")}
                value={row.kind}
                onChange={(e) => {
                  const kind = e.target.value as RowKind;
                  setRow(i, {
                    kind,
                    unit: kind === "NUMBER" ? row.unit : null,
                    ranges: kind === "NUMBER" ? (row.ranges.length ? row.ranges : [newRange()]) : [],
                    options: kind === "CHOICE" ? row.options : [],
                  });
                }}
                className="h-9"
              >
                {(multi ? MULTI_KINDS : ALL_KINDS).map((k) => <option key={k} value={k}>{t(`lab.kind.${k}`)}</option>)}
              </Select>
            );
            const nameInput = (
              <>
                <Input
                  aria-label={t("lab.rowName")}
                  placeholder={row.kind === "HEADER" ? t("lab.headerPlaceholder") : t("lab.rowName")}
                  value={row.name}
                  maxLength={200}
                  aria-invalid={nameError ? true : undefined}
                  onChange={(e) => setRow(i, { name: e.target.value })}
                  className={cn("h-9", row.kind === "HEADER" && "font-semibold")}
                />
                {nameError && <p className="mt-1 text-xs font-medium text-danger">{nameError}</p>}
              </>
            );

            if (row.kind === "HEADER") {
              return (
                <tbody key={row.id} className="border-t border-border bg-muted/30">
                  <tr>
                    <td className="px-3 py-2 align-top text-muted-foreground tabular-nums">{i + 1}</td>
                    <td className="px-2 py-2">{nameInput}</td>
                    <td className="px-2 py-2">{kindSelect}</td>
                    <td colSpan={3} />
                    {priceCell(row)}
                    <td className="px-2 py-2">{tools}</td>
                  </tr>
                </tbody>
              );
            }

            if (row.kind !== "NUMBER") {
              return (
                <tbody key={row.id} className="border-t border-border">
                  <tr className="align-top">
                    <td className="px-3 py-2 pt-4 text-muted-foreground tabular-nums">{i + 1}</td>
                    <td className="px-2 py-2">{nameInput}</td>
                    <td className="px-2 py-2">{kindSelect}</td>
                    <td className="px-2 py-2" />
                    <td colSpan={2} className="px-2 py-2">
                      {row.kind === "CHOICE" && <ChoiceOptions row={row} error={err(`rows[${i}].options`)} onChange={(options) => setRow(i, { options })} />}
                      {row.kind === "POS_NEG" && (
                        <label className="flex items-center gap-2 text-sm">
                          <span className="text-muted-foreground">{t("lab.normalAnswer")}:</span>
                          <Select value={row.normalPositive ? "1" : "0"} onChange={(e) => setRow(i, { normalPositive: e.target.value === "1" })} className="h-9 w-36">
                            <option value="0">{t("lab.negative")}</option>
                            <option value="1">{t("lab.positive")}</option>
                          </Select>
                        </label>
                      )}
                      {row.kind === "TEXT" && multi && (
                        <div className="flex flex-wrap gap-2">
                          {columns.map((c, ci) => (
                            <label key={c.id} className="text-xs">
                              <span className="mb-0.5 block text-muted-foreground">{t("lab.normIn", { column: c.name || `${t("lab.column")} ${ci + 1}` })}</span>
                              <Input
                                aria-label={`${row.name} — ${c.name} — ${t("lab.norm")}`}
                                value={row.columnNorms?.[c.id] ?? ""}
                                maxLength={100}
                                onChange={(e) => setRow(i, { columnNorms: { ...(row.columnNorms ?? {}), [c.id]: e.target.value } })}
                                className="h-9 w-32"
                              />
                            </label>
                          ))}
                        </div>
                      )}
                      {row.kind === "TEXT" && !multi && (
                        <div className="space-y-1">
                          <Input
                            aria-label={t("lab.normalTextLabel")}
                            placeholder={t("lab.normalTextPlaceholder")}
                            value={row.normalText ?? ""}
                            maxLength={100}
                            onChange={(e) => setRow(i, { normalText: e.target.value || null })}
                            className="h-9"
                          />
                          <p className="text-xs text-muted-foreground">{t("lab.textHint")}</p>
                        </div>
                      )}
                      {row.kind === "TEXT" && (
                        <label className="mt-2 block text-xs">
                          <span className="mb-0.5 block text-muted-foreground">{t("lab.defaultTextLabel")}</span>
                          <Input
                            aria-label={`${row.name} — ${t("lab.defaultTextLabel")}`}
                            placeholder={t("lab.defaultTextPlaceholder")}
                            value={row.defaultText ?? ""}
                            maxLength={200}
                            onChange={(e) => setRow(i, { defaultText: e.target.value || null })}
                            className="h-9 w-48"
                          />
                        </label>
                      )}
                    </td>
                    {priceCell(row)}
                    <td className="px-2 py-2">{tools}</td>
                  </tr>
                </tbody>
              );
            }

            const lines = row.ranges.length > 0 ? row.ranges : [null];
            return (
              <tbody key={row.id} className="border-t border-border">
                {lines.map((range, j) => {
                  const problem = range ? rangeError(i, j) : undefined;
                  return (
                    <tr key={j} className={cn("align-top", range?.kind === "CRITICAL" && "bg-red-50/60")}>
                      {j === 0 ? (
                        <>
                          <td className="px-3 py-2 pt-4 text-muted-foreground tabular-nums">{i + 1}</td>
                          <td className="px-2 py-2">{nameInput}</td>
                          <td className="px-2 py-2">{kindSelect}</td>
                          <td className="px-2 py-2">
                            <Input aria-label={t("lab.unit")} placeholder={t("lab.unit")} value={row.unit ?? ""} maxLength={30} onChange={(e) => setRow(i, { unit: e.target.value || null })} className="h-9" />
                          </td>
                        </>
                      ) : (
                        <td colSpan={4} />
                      )}
                      <td className="px-2 py-2">
                        <button
                          type="button"
                          onClick={() => {
                            if (!range) setRow(i, { ranges: [newRange()] });
                            setEditingWho({ row: i, range: j });
                          }}
                          className={cn(
                            "flex h-9 w-full items-center rounded-lg border border-border bg-card px-3 text-left hover:border-primary/50",
                            range?.kind === "CRITICAL" && "border-red-200 text-red-800",
                          )}
                        >
                          <span className="truncate">
                            {range?.kind === "CRITICAL" && `${t("lab.rangeCritical")}: `}
                            {refLabel(range, t) || <span className="text-muted-foreground">{t("lab.forEveryone")}</span>}
                          </span>
                        </button>
                      </td>
                      <td className="px-2 py-2">
                        <RangeCell
                          label={`${row.name || t("lab.rowName")} — ${t("lab.norm")}`}
                          value={range ?? newRange()}
                          invalid={Boolean(problem)}
                          onChange={(v) => (range ? setRange(i, j, v) : setRow(i, { ranges: [newRange(v)] }))}
                        />
                        {problem && <p className="mt-1 text-xs font-medium text-danger">{problem}</p>}
                      </td>
                      {j === 0 ? priceCell(row) : pricing.mode === "ROWS" && <td />}
                      <td className="px-2 py-2">
                        {j === 0 ? (
                          tools
                        ) : (
                          <div className="flex justify-end">
                            <Button size="icon" variant="ghost" aria-label={t("common.remove")} onClick={() => setRow(i, { ranges: row.ranges.filter((_, m) => m !== j) })}><X /></Button>
                          </div>
                        )}
                      </td>
                    </tr>
                  );
                })}
                <tr>
                  <td colSpan={4} />
                  <td colSpan={pricing.mode === "ROWS" ? 4 : 3} className="px-2 pb-2">
                    <button
                      type="button"
                      className="inline-flex items-center gap-1 text-xs font-medium text-primary hover:underline"
                      onClick={() => {
                        setRow(i, { ranges: [...row.ranges, newRange()] });
                        setEditingWho({ row: i, range: row.ranges.length });
                      }}
                    >
                      <Plus className="size-3.5" /> {t("lab.addNormFor")}
                    </button>
                  </td>
                </tr>
              </tbody>
            );
          })}
        </table>
      </Card>

      <div className="mt-4 flex flex-wrap items-center gap-2">
        <Button onClick={() => addRow(multi ? "TEXT" : "NUMBER")}><Plus /> {t("lab.addIndicator")}</Button>
        {(multi ? ["HEADER" as RowKind] : EXTRA_KINDS).map((k) => (
          <Button key={k} variant="secondary" size="sm" onClick={() => addRow(k)}><Plus /> {t(`lab.kind.${k}`)}</Button>
        ))}
        <Button variant="secondary" size="sm" className="ml-auto" onClick={() => setPasting(true)}><ClipboardPaste /> {t("lab.paste")}</Button>
      </div>
      <div className="mt-6 flex justify-end">
        <Button size="lg" onClick={submit} disabled={busy}>{t("common.save")}</Button>
      </div>

      {editingWho && rows[editingWho.row]?.ranges[editingWho.range] && (
        <WhoDialog
          range={rows[editingWho.row]!.ranges[editingWho.range]!}
          onClose={() => setEditingWho(null)}
          onSave={(patch) => { setRange(editingWho.row, editingWho.range, patch); setEditingWho(null); }}
        />
      )}
      {pasting && (
        <PasteDialog
          onClose={() => setPasting(false)}
          onAdd={(pasted) => {
            // In a form with columns every pasted indicator becomes a text row; its norms are written per column.
            const added = multi ? pasted.map((r) => (r.kind === "HEADER" ? r : { ...r, kind: "TEXT" as RowKind, ranges: [], options: [] })) : pasted;
            setRows((rs) => [...rs.filter((r) => !isBlank(r)), ...added]);
            setPasting(false);
          }}
        />
      )}
    </>
  );
}

function hasNorm(r: ReferenceRange): boolean {
  return r.low != null || r.high != null || Boolean(r.text?.trim());
}

/** A freshly added, untouched row: replaced rather than kept when rows are pasted or added. */
function isBlank(r: FormRow): boolean {
  return r.name.trim() === "" && !r.unit && r.ranges.every((x) => x.low == null && x.high == null && !x.text);
}

/** The norm as one text box: "130 - 160", "≤ 5", "manfiy". Keeps what is being typed and follows outside changes. */
function RangeCell({ label, value, invalid, onChange }: { label: string; value: ReferenceRange; invalid: boolean; onChange: (v: Pick<ReferenceRange, "low" | "high" | "text">) => void }) {
  const { t } = useTranslation();
  // A norm written as words ("manfiy", "1:40 gacha") stays a text box; numbers get "from" and "to" fields.
  if (value.text) {
    return (
      <Input
        aria-label={label}
        value={value.text}
        maxLength={60}
        aria-invalid={invalid ? true : undefined}
        onChange={(e) => onChange(e.target.value.trim() ? { low: null, high: null, text: e.target.value } : { low: null, high: null, text: null })}
        className="h-9"
      />
    );
  }
  return (
    <div className="flex items-center gap-1.5">
      <NumberCell label={`${label} — ${t("lab.from")}`} placeholder={t("lab.from")} value={value.low ?? null} invalid={invalid} onChange={(low) => onChange({ low, high: value.high ?? null, text: null })} />
      <span className="text-muted-foreground">–</span>
      <NumberCell label={`${label} — ${t("lab.to")}`} placeholder={t("lab.to")} value={value.high ?? null} invalid={invalid} onChange={(high) => onChange({ low: value.low ?? null, high, text: null })} />
    </div>
  );
}

/** Decimal input that keeps what is being typed ("4," or "0,5") and follows outside changes. */
function NumberCell({ label, placeholder, value, invalid, onChange }: { label: string; placeholder: string; value: number | null; invalid: boolean; onChange: (v: number | null) => void }) {
  const show = (n: number | null) => (n === null ? "" : String(n).replace(".", ","));
  const [text, setText] = React.useState(show(value));
  React.useEffect(() => {
    if (parseDecimal(text) !== value) setText(show(value));
    // eslint-disable-next-line react-hooks/exhaustive-deps -- only outside changes of the value matter
  }, [value]);
  return (
    <Input
      aria-label={label}
      placeholder={placeholder}
      inputMode="decimal"
      value={text}
      aria-invalid={invalid ? true : undefined}
      onChange={(e) => {
        const next = e.target.value.replace(/[^0-9.,-]/g, "").slice(0, 16);
        setText(next);
        onChange(parseDecimal(next));
      }}
      className="h-9 w-[5.5rem] text-right tabular-nums"
    />
  );
}

/** Ready answer lists for common list results, in the interface language (which answer is normal stays the lab's choice). */
const PRESETS = ["presetPlus", "presetFound", "presetClear"] as const;

/**
 * A list result: the lab writes the possible answers once (one per line) and ticks the normal one(s); the lab worker
 * then picks from this list, and any answer that is not ticked is flagged as out of norm.
 */
function ChoiceOptions({ row, error, onChange }: { row: FormRow; error?: string; onChange: (o: FormRow["options"]) => void }) {
  const { t } = useTranslation();
  const set = (k: number, patch: Partial<FormRow["options"][number]>) => onChange(row.options.map((x, m) => (m === k ? { ...x, ...patch } : x)));
  return (
    <div className="space-y-1.5">
      {row.options.length === 0 && (
        <div className="flex flex-wrap items-center gap-1.5 text-xs">
          <span className="text-muted-foreground">{t("lab.presets")}:</span>
          {PRESETS.map((key) => (
            <button
              key={key}
              type="button"
              onClick={() => onChange(t(`lab.${key}`).split(" / ").map((label, i) => ({ label, normal: i === 0 })))}
              className="rounded-full border border-border px-2.5 py-0.5 font-medium hover:bg-muted"
            >
              {t(`lab.${key}`)}
            </button>
          ))}
        </div>
      )}
      {row.options.map((o, k) => (
        <div key={k} className="flex items-center gap-2">
          <Input
            aria-label={`${t("lab.option")} ${k + 1}`}
            placeholder={`${t("lab.option")} ${k + 1}`}
            value={o.label}
            maxLength={100}
            onChange={(e) => set(k, { label: e.target.value })}
            className="h-9 flex-1"
          />
          <label className="flex shrink-0 cursor-pointer items-center gap-1.5 text-xs">
            <input type="checkbox" className="size-4 accent-primary" checked={o.normal} onChange={(e) => set(k, { normal: e.target.checked })} />
            {t("lab.isNormal")}
          </label>
          <Button size="icon" variant="ghost" aria-label={t("common.remove")} onClick={() => onChange(row.options.filter((_, m) => m !== k))}><X /></Button>
        </div>
      ))}
      <button type="button" className="inline-flex items-center gap-1 whitespace-nowrap text-xs font-medium text-primary hover:underline" onClick={() => onChange([...row.options, { label: "", normal: false }])}>
        <Plus className="size-3.5" /> {t("lab.addOption")}
      </button>
      <p className="text-xs text-muted-foreground">{t("lab.choiceHint")}</p>
      {error && <p className="text-xs font-medium text-danger">{error}</p>}
    </div>
  );
}

/** Whom one norm is for: sex, age, state; or a critical (panic) limit instead of a normal range. */
function WhoDialog({ range, onClose, onSave }: { range: ReferenceRange; onClose: () => void; onSave: (r: Partial<ReferenceRange>) => void }) {
  const { t } = useTranslation();
  const [r, setR] = React.useState(range);
  const set = (patch: Partial<ReferenceRange>) => setR((x) => ({ ...x, ...patch }));
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent>
        <DialogTitle>{t("lab.refFor")}</DialogTitle>
        <DialogDescription>{t("lab.refForHint")}</DialogDescription>
        <div className="mt-5 grid gap-4 sm:grid-cols-2">
          <Field label={t("patients.gender")}>
            <Select value={r.sex} onChange={(e) => set({ sex: e.target.value as ReferenceRange["sex"] })}>
              <option value="ANY">{t("lab.sexAny")}</option>
              <option value="MALE">{t("gender.MALE")}</option>
              <option value="FEMALE">{t("gender.FEMALE")}</option>
            </Select>
          </Field>
          <Field label={t("lab.state")}>
            <Select value={r.state} onChange={(e) => set({ state: e.target.value as PhysioState })}>
              {STATES.map((s) => <option key={s} value={s}>{t(`lab.stateName.${s}`)}</option>)}
            </Select>
          </Field>
          <AgeInput label={t("lab.ageFrom")} value={r.ageFrom ?? null} onChange={(ageFrom) => set({ ageFrom })} />
          <AgeInput label={t("lab.ageTo")} value={r.ageTo ?? null} onChange={(ageTo) => set({ ageTo })} />
          {r.state === "CUSTOM" && (
            <Field label={t("lab.customState")}>
              <Input value={r.customState ?? ""} maxLength={60} onChange={(e) => set({ customState: e.target.value })} />
            </Field>
          )}
          <label className="flex cursor-pointer items-center gap-3 text-sm sm:col-span-2">
            <input type="checkbox" className="size-4 accent-primary" checked={r.kind === "CRITICAL"} onChange={(e) => set({ kind: e.target.checked ? "CRITICAL" : "NORMAL" })} />
            {t("lab.criticalHint")}
          </label>
        </div>
        <DialogFooter>
          <Button variant="ghost" onClick={onClose}>{t("common.cancel")}</Button>
          <Button onClick={() => onSave({ kind: r.kind, sex: r.sex, state: r.state, customState: r.state === "CUSTOM" ? r.customState : null, ageFrom: r.ageFrom, ageTo: r.ageTo })}>{t("common.save")}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function AgeInput({ label, value, onChange }: { label: string; value: { value: number; unit: "DAYS" | "MONTHS" | "YEARS" } | null; onChange: (v: { value: number; unit: "DAYS" | "MONTHS" | "YEARS" } | null) => void }) {
  const { t } = useTranslation();
  return (
    <Field label={label}>
      <div className="flex gap-2">
        <Input
          aria-label={label}
          inputMode="numeric"
          value={value?.value ?? ""}
          onChange={(e) => {
            const digits = e.target.value.replace(/\D/g, "").slice(0, 4);
            onChange(digits === "" ? null : { value: Number(digits), unit: value?.unit ?? "YEARS" });
          }}
          className="w-24 text-right tabular-nums"
        />
        <Select aria-label={`${label} — ${t("lab.ageUnit")}`} value={value?.unit ?? "YEARS"} disabled={!value} onChange={(e) => value && onChange({ ...value, unit: e.target.value as "DAYS" | "MONTHS" | "YEARS" })} className="w-28">
          <option value="DAYS">{t("lab.days")}</option>
          <option value="MONTHS">{t("lab.months")}</option>
          <option value="YEARS">{t("lab.years")}</option>
        </Select>
      </div>
    </Field>
  );
}

/** Copy rows from Excel (name · unit · whom for · norm) and paste them in one go. */
function PasteDialog({ onClose, onAdd }: { onClose: () => void; onAdd: (rows: FormRow[]) => void }) {
  const { t } = useTranslation();
  const [text, setText] = React.useState("");
  const rows = React.useMemo(() => parsePastedRows(text), [text]);
  return (
    <Dialog open onOpenChange={(o) => !o && onClose()}>
      <DialogContent className="max-w-3xl">
        <DialogTitle>{t("lab.paste")}</DialogTitle>
        <DialogDescription>{t("lab.pasteHint")}</DialogDescription>
        <Textarea
          autoFocus
          value={text}
          onChange={(e) => setText(e.target.value)}
          placeholder={"Gemoglobin (HGB)\tg/l\tErkak\t130 - 160\nGemoglobin (HGB)\tg/l\tAyol\t120 - 140"}
          className="mt-4 h-40 font-mono text-xs"
        />
        {rows.length > 0 && (
          <div className="mt-3 max-h-56 overflow-y-auto rounded-lg border border-border">
            <table className="w-full text-xs">
              <tbody className="divide-y divide-border">
                {rows.map((r) => (
                  <tr key={r.id} className={cn(r.kind === "HEADER" && "bg-muted/40 font-semibold")}>
                    <td className="px-2 py-1">{r.name}</td>
                    <td className="px-2 py-1 text-muted-foreground">{r.unit}</td>
                    <td className="px-2 py-1">{r.ranges.map((x) => [refLabel(x, t) || t("lab.forEveryone"), formatRangeText(x)].join(": ")).join("; ")}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <DialogFooter>
          <Button variant="ghost" onClick={onClose}>{t("common.cancel")}</Button>
          <Button disabled={rows.length === 0} onClick={() => onAdd(rows)}>{t("lab.pasteAdd", { count: rows.length })}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

/**
 * How Reception sees this form: one price for the whole form, a test in the section's category (owner's decision,
 * 2026-12-15: one price per form). A form priced per row or heading, or linked by hand to several services, before
 * that keeps its way until it is switched to one price.
 */
function PricingPanel({
  pricing,
  onChange,
  canPrice,
  sectionName,
  total,
  error,
  links,
}: {
  pricing: Pricing;
  onChange: (p: Pricing) => void;
  canPrice: boolean;
  sectionName?: string;
  total: number;
  error?: string;
  links: React.ReactNode;
}) {
  const { t } = useTranslation();
  // The older ways show only on a form that still uses them, so it can be switched to one price.
  const modes: Pricing["mode"][] = pricing.mode === "FORM" ? ["FORM"] : ["FORM", pricing.mode];
  return (
    <div className="space-y-3">
      <div className="text-sm font-medium">{t("lab.pricing")}</div>
      <div className={cn("flex flex-wrap gap-2", modes.length === 1 && "hidden")}>
        {modes.map((m) => (
          <button
            key={m}
            type="button"
            disabled={!canPrice}
            onClick={() => onChange({ ...pricing, mode: m })}
            className={cn(
              "rounded-full border px-3 py-1 text-sm font-medium disabled:opacity-60",
              pricing.mode === m ? "border-primary bg-primary text-primary-foreground" : "border-border hover:bg-muted",
            )}
          >
            {t(`lab.priceMode.${m}`)}
          </button>
        ))}
      </div>
      {pricing.mode === "FORM" && (
        <Field label={t("lab.formPrice")} hint={t("lab.formPriceHint")}>
          <MoneyInput value={pricing.formPrice} disabled={!canPrice} onValueChange={(formPrice) => onChange({ ...pricing, formPrice })} suffix={t("common.sum")} />
        </Field>
      )}
      {pricing.mode === "ROWS" && (
        <p className="text-sm text-muted-foreground">{t("lab.rowPricesHint", { total: total.toLocaleString("ru-RU") })}</p>
      )}
      {pricing.mode === "LINKS" && links}
      {pricing.mode !== "LINKS" && (
        <p className={cn("text-xs", sectionName ? "text-muted-foreground" : "font-medium text-amber-700")}>
          {sectionName ? t("lab.categoryHint", { section: sectionName }) : t("lab.needSection")}
        </p>
      )}
      {!canPrice && <p className="text-xs text-muted-foreground">{t("lab.noPriceRight")}</p>}
      {error && <p className="text-xs font-medium text-danger">{error}</p>}
    </div>
  );
}

/** Result columns of a multi-column form: a smear from three points (Uretra / Vagina / Servikal), titres, … */
function ColumnsCard({
  columns,
  onChange,
  onToggle,
  errorAt,
}: {
  columns: FormColumn[];
  onChange: (c: FormColumn[]) => void;
  onToggle: (on: boolean) => void;
  errorAt: (path: string) => string | undefined;
}) {
  const { t } = useTranslation();
  const on = columns.length > 0;
  return (
    <Card className="mb-5 space-y-3 p-5">
      <label className="flex cursor-pointer items-center gap-3 text-sm font-medium">
        <input type="checkbox" className="size-4 accent-primary" checked={on} onChange={(e) => onToggle(e.target.checked)} />
        <Columns3 className="size-4 text-muted-foreground" /> {t("lab.columnsToggle")}
      </label>
      <p className="text-xs text-muted-foreground">{t("lab.columnsHint")}</p>
      {on && (
        <div className="flex flex-wrap items-start gap-2">
          {columns.map((c, i) => (
            <div key={c.id} className="flex items-center gap-1">
              <Input
                aria-label={`${t("lab.column")} ${i + 1}`}
                placeholder={`${t("lab.column")} ${i + 1}`}
                value={c.name}
                maxLength={40}
                aria-invalid={errorAt(`columns[${i}].name`) ? true : undefined}
                onChange={(e) => onChange(columns.map((x, j) => (j === i ? { ...x, name: e.target.value } : x)))}
                className="h-9 w-36"
              />
              <Button size="icon" variant="ghost" aria-label={t("common.remove")} disabled={columns.length <= 2} onClick={() => onChange(columns.filter((_, j) => j !== i))}><X /></Button>
            </div>
          ))}
          {columns.length < 8 && (
            <Button variant="secondary" size="sm" onClick={() => onChange([...columns, { id: uuid(), name: "" }])}><Plus /> {t("lab.addColumn")}</Button>
          )}
        </div>
      )}
      {(errorAt("columns") ?? columns.map((_, i) => errorAt(`columns[${i}].name`)).find(Boolean)) && (
        <p className="text-xs font-medium text-danger">{errorAt("columns") ?? columns.map((_, i) => errorAt(`columns[${i}].name`)).find(Boolean)}</p>
      )}
    </Card>
  );
}
