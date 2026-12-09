import type * as React from "react";
import { createPortal } from "react-dom";

/** The shared `#print-root` element, created on first use. */
function printRoot(): HTMLElement {
  let el = document.getElementById("print-root");
  if (!el) {
    el = document.createElement("div");
    el.id = "print-root";
    document.body.appendChild(el);
  }
  return el;
}

/**
 * Renders [children] only for printing (hidden on screen); see `printDocument`. The portal renders in the same commit
 * as its parent, so a print started one frame later always finds the document in place.
 */
export function PrintPortal({ children }: { children: React.ReactNode }) {
  return createPortal(children, printRoot());
}
