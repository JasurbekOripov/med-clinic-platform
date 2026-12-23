/**
 * Prints one document from the page: the document is rendered into `#print-root` (see `PrintPortal`), everything else
 * is hidden by print CSS, and the paper size is set for this print only (80 mm receipt roll or A4).
 * The browser's print dialog lets staff pick the printer; silent printing needs the Print Agent (later).
 */
export type PaperSize = "receipt80" | "a4" | "label" | "labelPortrait";

const PAGE_CSS: Record<PaperSize, string> = {
  receipt80: "@page { size: 80mm auto; margin: 2mm 3mm; }",
  // No page margin: Chrome and Edge print their header and footer (page address such as "localhost:8081", date, title)
  // in the margin, so without one they print none. `A4Page` keeps 15 mm on every side of every page itself.
  a4: "@page { size: A4; margin: 0; }",
  // ASSUMPTION: 40 x 25 mm thermal tube labels (the common size for blood tubes; the clinic's label printer is not
  // known yet). One label per page; the label printer's driver must have the same paper size set.
  label: "@page { size: 40mm 25mm; margin: 0; }",
  // The same label on paper fed the other way (25 mm wide, 40 mm tall): the label is printed turned a quarter turn.
  labelPortrait: "@page { size: 25mm 40mm; margin: 0; }",
};

export function printDocument(paper: PaperSize): void {
  const style = document.createElement("style");
  style.dataset.print = paper;
  style.textContent = PAGE_CSS[paper];
  document.head.appendChild(style);
  document.body.classList.add("printing");
  const cleanup = () => {
    style.remove();
    document.body.classList.remove("printing");
    window.removeEventListener("afterprint", cleanup);
  };
  window.addEventListener("afterprint", cleanup);
  window.print();
  // Some browsers return from print() only after the dialog closes but never fire afterprint.
  setTimeout(cleanup, 1000);
}
