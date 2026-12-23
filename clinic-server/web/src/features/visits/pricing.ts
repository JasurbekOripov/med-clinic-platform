import type { ServiceItem } from "@/api/types";

/**
 * Preview of what the server will charge, so Reception sees the total before saving. The server is the authority:
 * these mirror `ServiceDetails.priceFor` and `VisitDiscount.of` (half-up rounding to whole sum).
 */
export function priceFor(service: Pick<ServiceItem, "price" | "perDoctor" | "doctorPrices">, doctorId: string | undefined): number {
  if (!service.perDoctor || !doctorId) return service.price;
  return service.doctorPrices.find((d) => d.staffId === doctorId)?.price ?? service.price;
}

/**
 * What a service costs, for lists: its price, or for a consultation (no general price, owner 2026-12-23) the range of
 * its ticked doctors' own prices, e.g. "150 000 – 200 000"; empty while no doctor is ticked.
 */
export function priceLabel(service: Pick<ServiceItem, "price" | "perDoctor" | "doctorPrices" | "doctorIds">, format: (n: number) => string): string {
  if (!service.perDoctor) return format(service.price);
  const prices = service.doctorIds.map((id) => priceFor(service, id));
  if (prices.length === 0) return "—";
  const min = Math.min(...prices);
  const max = Math.max(...prices);
  return min === max ? format(min) : `${format(min)} – ${format(max)}`;
}

export function discountOf(price: number, percent: number | undefined): number {
  if (!percent) return 0;
  return Math.floor((price * percent + 50) / 100);
}
