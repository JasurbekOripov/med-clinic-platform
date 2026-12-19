import * as React from "react";
import { useTranslation } from "react-i18next";
import { formatDate, formatDateTime } from "@medclinic/web-ui/lib/format";
import { cn } from "@medclinic/web-ui/lib/utils";
import type { LabResult, PrintSettings } from "@/api/types";
import { flagMark, formatValue, isAbnormal, isCritical } from "@/features/lab/flags";
import { allNorms } from "@/features/lab/refLabel";
import { ageOn } from "@/features/patients/age";
import { A4Page, LetterheadHeader, SignatureFooter } from "./Letterhead";

/**
 * A4 lab result in the layout clinics already use: patient table (name, birth date and sex, test and result dates),
 * then per test its title and indicator · result · norm · unit. The norm column lists every group's norm ("Erkak
 * 130–160; Ayol 120–140"); the flag (↑/↓, bold) is computed against the norm that applies to this patient.
 *
 * [results] are the tests of one visit and one lab section, printed together (owner's decision, 2026-12-15: one print
 * for Bioximiya with its 2-3 tests): the patient table once, each test under its own title, and one signature per lab
 * worker who made them ready.
 *
 * One sheet (owner, 2026-12-19: "spermogram and smears printed with one button, on one sheet, smaller text"): the
 * tests' part shrinks just enough for the whole printout to fit one A4 page, measured before printing; never below
 * [MIN_SCALE], below which it flows onto a second page instead.
 */
export function LabResultDocument({ results, clinic }: { results: LabResult[]; clinic: PrintSettings | undefined }) {
  const { t } = useTranslation();
  const first = results[0];
  if (!first) return null;
  const p = first.patient;
  const states = [...new Set(results.map(stateOf(t)).filter((s): s is string => s != null))];
  const ordered = results.map((r) => r.createdAt).sort()[0];
  const ready = results.map((r) => r.readyAt).filter((x): x is string => x != null).sort().at(-1);
  const facts: [string, string][] = [
    [t("lab.patientName"), p?.fullName ?? "—"],
    [t("lab.birthAndSex"), p ? `${formatDate(p.birthDate)} (${t("patients.age", { count: ageOn(p.birthDate) })}) / ${t(`gender.${p.gender}`)}` : "—"],
    // The card number is not printed (owner, 2026-12-19).
    [t("lab.orderedAt"), formatDateTime(ordered)],
    // When the sample was taken stays on record (entry screen, audit) but is not printed (owner's decision, 2026-12-12).
    [t("lab.readyAt"), ready ? formatDateTime(ready) : "—"],
    // The lab section (IFA, IXLA...) is internal to the lab and doctors: it is not printed for the patient.
    ...(states.length > 0 ? [[t("lab.state"), states.join("; ")] as [string, string]] : []),
  ];
  // One signature per person who made a test ready, with that person's signature from one of their results.
  const signers = new Map<string, LabResult>();
  for (const r of results) if (r.readyByName && !signers.has(r.readyByName)) signers.set(r.readyByName, r);
  if (signers.size === 0) signers.set("", first);
  return (
    <FitToPage>
      {(testsRef, scale) => (
    <A4Page>
      <LetterheadHeader clinic={clinic} />
      {/* Compact (owner, 2026-12-19): two facts per line. */}
      <table className="mt-3 w-full border-collapse font-sans text-[9pt] leading-snug">
        <tbody>
          {pairs(facts).map((line) => (
            <tr key={line[0]?.[0]}>
              {line.map(([label, value], j) => (
                <React.Fragment key={label}>
                  <th className="w-36 border border-neutral-500 bg-neutral-100 px-2 py-px text-left font-semibold">{label}</th>
                  <td colSpan={line.length === 1 ? 3 : 1} className={cn("border border-neutral-500 px-2 py-px", label === facts[0]?.[0] && j === 0 && "font-bold")}>{value}</td>
                </React.Fragment>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
      <div ref={testsRef} style={scale < 1 ? { zoom: scale } : undefined}>
        {results.map((result) => <TestBlock key={result.id} result={result} />)}
        <p className="mt-3 font-sans text-[8.5pt] text-neutral-600">{t("lab.legend")}</p>
      </div>

      {[...signers.values()].map((r) => (
        <SignatureFooter key={r.id} role={t("lab.performedBy")} name={r.readyByName} signatureUrl={`/api/v1/lab/results/${r.id}/signature`} clinic={clinic} compact />
      ))}
    </A4Page>
      )}
    </FitToPage>
  );
}

/** Two facts per line: name and birth date, then the analysis and result dates side by side (owner, 2026-12-19). */
function pairs(facts: [string, string][]): [string, string][][] {
  const out: [string, string][][] = [];
  for (let i = 0; i < facts.length; i += 2) out.push(facts.slice(i, i + 2));
  return out;
}

/** Smallest shrink of the tests (text about 5.5 pt): smaller would be hard to read, so the rest goes to page 2. */
const MIN_SCALE = 0.55;
/** One A4 page's content height (297 mm − 2 × 15 mm margins), less 4 mm so rounding never spills onto a second page. */
const PAGE_MM = 263;
const MM = 96 / 25.4;

/**
 * Measures the printout before it is printed (it is hidden on screen, so it is shown off-screen for that moment,
 * before the browser paints) and returns the scale of the tests' part at which everything, signature included, fills
 * one page: as large as fits (owner, 2026-12-19: "bigger results"), never above 1 or below [MIN_SCALE]. Zoom does
 * not shrink a page exactly in proportion (borders, line rounding), so it measures again a few times.
 */
function FitToPage({ children }: { children: (testsRef: React.RefObject<HTMLDivElement | null>, scale: number) => React.ReactNode }) {
  const testsRef = React.useRef<HTMLDivElement | null>(null);
  const [scale, setScale] = React.useState(1);
  React.useLayoutEffect(() => {
    const tests = testsRef.current;
    const article = tests?.closest("article");
    const root = document.getElementById("print-root");
    if (!tests || !article || !root) return;
    const saved = root.getAttribute("style");
    root.setAttribute("style", "display:block;position:fixed;left:-10000px;top:0;width:210mm;visibility:hidden");
    // The content's height: the article itself is at least a page tall, so measure to the bottom of its last child.
    const height = () => {
      const last = article.lastElementChild;
      return last ? last.getBoundingClientRect().bottom - article.getBoundingClientRect().top : 0;
    };
    try {
      const target = PAGE_MM * MM;
      tests.style.zoom = "";
      if (height() <= target) return;
      let s = 1;
      for (let i = 0; i < 4; i++) {
        const fixed = height() - tests.getBoundingClientRect().height;
        const own = tests.getBoundingClientRect().height / s;
        s = Math.max(MIN_SCALE, Math.min(1, (target - fixed) / own));
        tests.style.zoom = String(s);
        if (s === MIN_SCALE) break;
      }
      while (height() > target && s > MIN_SCALE) {
        s = Math.max(MIN_SCALE, s - 0.01);
        tests.style.zoom = String(s);
      }
      setScale(s);
    } finally {
      tests.style.zoom = "";
      if (saved == null) root.removeAttribute("style");
      else root.setAttribute("style", saved);
    }
  }, []);
  return <>{children(testsRef, scale)}</>;
}

const stateOf = (t: (k: string) => string) => (r: LabResult): string | null =>
  r.state === "NONE" ? null : r.state === "CUSTOM" ? r.customState ?? null : t(`lab.stateName.${r.state}`);

/**
 * One test of the printout: its title, its table, the lab's comment and a correction note. It follows straight on
 * from the patient table (owner, 2026-12-19: no empty space): a long test flows onto the next page row by row (the
 * table head repeats there) instead of jumping whole to a new page; only the title is kept with the table.
 */
function TestBlock({ result }: { result: LabResult }) {
  const { t } = useTranslation();
  return (
    <div>
      <h1 className="mt-3 break-after-avoid text-center font-sans text-[13pt] font-bold uppercase tracking-wide">
        {result.templateName ?? result.serviceName} <span className="font-semibold">({t("lab.results")})</span>
      </h1>
      {result.columns.length > 0 ? (
        <CellsTable result={result} />
      ) : (
      <table className="mt-2 w-full border-collapse font-sans text-[10pt] leading-tight">
        <thead>
          <tr className="bg-neutral-200 text-[9.5pt]">
            <th className="border border-neutral-500 px-2 py-0.5 text-left">{t("lab.indicator")}</th>
            <th className="w-32 border border-neutral-500 px-2 py-0.5 text-center">{t("lab.result")}</th>
            <th className="border border-neutral-500 px-2 py-0.5 text-center">{t("lab.norm")}</th>
            <th className="w-24 border border-neutral-500 px-2 py-0.5 text-center">{t("lab.unit")}</th>
          </tr>
        </thead>
        <tbody>
          {result.rows.map(({ row, value, flag }) =>
            row.kind === "HEADER" ? (
              <tr key={row.id}>
                <td colSpan={4} className="border border-neutral-500 bg-neutral-50 px-2 py-px font-bold uppercase tracking-wide">{row.name}</td>
              </tr>
            ) : (
              <tr key={row.id} className="break-inside-avoid align-top">
                <td className="border border-neutral-500 px-2 py-px font-semibold">{row.name}</td>
                <td className={cn("whitespace-pre-line border border-neutral-500 px-2 py-px text-center tabular-nums", isAbnormal(flag) && "font-bold", isCritical(flag) && "underline")}>
                  {display(value, row.kind, row.decimals, t)} {flagMark(flag)}
                </td>
                <td className="border border-neutral-500 px-2 py-px text-center">{allNorms(row, t)}</td>
                <td className="border border-neutral-500 px-2 py-px text-center">{row.unit}</td>
              </tr>
            ),
          )}
        </tbody>
      </table>
      )}
      {result.comment && <p className="mt-4 whitespace-pre-line"><span className="font-sans text-[10pt] font-bold">{t("lab.comment")}: </span>{result.comment}</p>}
      {result.correctedAt && (
        <p className="mt-3 font-sans text-[9pt] text-neutral-700">{t("lab.correctedNote", { date: formatDateTime(result.correctedAt), reason: result.correctionReason })}</p>
      )}
    </div>
  );
}

function display(value: LabResult["rows"][number]["value"], kind: string, decimals: number, t: (k: string) => string): string {
  if (!value) return "—";
  if (kind === "NUMBER" && value.number != null) return formatValue(value.number, decimals);
  if (kind === "CHOICE") return value.choice ?? "—";
  if (kind === "POS_NEG" && value.positive != null) return t(value.positive ? "lab.positive" : "lab.negative");
  return value.text ?? "—";
}

/**
 * A form with several result columns (a smear from three points, titres): indicator · one column each · unit. A
 * column's norm, when the lab wrote one, is printed small under the value.
 */
function CellsTable({ result }: { result: LabResult }) {
  const { t } = useTranslation();
  const columns = result.columns;
  return (
    <table className="mt-2 w-full border-collapse font-sans text-[10pt] leading-tight">
      <thead>
        <tr className="bg-neutral-200 text-[9.5pt]">
          <th className="border border-neutral-500 px-2 py-0.5 text-left">{t("lab.indicator")}</th>
          {columns.map((c) => <th key={c.id} className="border border-neutral-500 px-2 py-0.5 text-center">{c.name}</th>)}
          <th className="w-20 border border-neutral-500 px-2 py-0.5 text-center">{t("lab.unit")}</th>
        </tr>
      </thead>
      <tbody>
        {result.rows.map(({ row, value }) =>
          row.kind === "HEADER" ? (
            <tr key={row.id}>
              <td colSpan={columns.length + 2} className="border border-neutral-500 bg-neutral-50 px-2 py-px font-bold uppercase tracking-wide">{row.name}</td>
            </tr>
          ) : (
            <tr key={row.id} className="break-inside-avoid align-top">
              <td className="border border-neutral-500 px-2 py-px font-semibold">{row.name}</td>
              {columns.map((c) => (
                <td key={c.id} className="border border-neutral-500 px-2 py-px text-center">
                  {value?.cells?.[c.id] ?? "—"}
                  {row.columnNorms?.[c.id] && <div className="text-[8pt] text-neutral-600">{t("lab.norm")}: {row.columnNorms[c.id]}</div>}
                </td>
              ))}
              <td className="border border-neutral-500 px-2 py-px text-center">{row.unit}</td>
            </tr>
          ),
        )}
      </tbody>
    </table>
  );
}
