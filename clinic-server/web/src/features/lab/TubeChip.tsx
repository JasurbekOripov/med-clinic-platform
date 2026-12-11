import { cn } from "@medclinic/web-ui/lib/utils";
import type { TubeColor } from "@/api/types";

export const TUBE_COLORS: TubeColor[] = ["RED", "GOLD", "YELLOW", "LAVENDER", "LIGHT_BLUE", "GREEN", "GRAY", "PINK", "BLACK", "WHITE"];

/** Cap colours as shown on screen (the same in light and dark themes: they stand for real tube caps). */
const SWATCH: Record<TubeColor, string> = {
  RED: "#d32f2f",
  GOLD: "#e0a800",
  YELLOW: "#fdd835",
  LAVENDER: "#8e6cc9",
  LIGHT_BLUE: "#4fa3e0",
  GREEN: "#2e9d57",
  GRAY: "#8a8f98",
  PINK: "#e76fa5",
  BLACK: "#222222",
  WHITE: "#ffffff",
};

export function TubeDot({ color, className }: { color: TubeColor | null | undefined; className?: string }) {
  return (
    <span
      aria-hidden
      className={cn("inline-block size-3.5 shrink-0 rounded-full border border-black/20", !color && "border-dashed bg-transparent", className)}
      style={color ? { backgroundColor: SWATCH[color] } : undefined}
    />
  );
}
