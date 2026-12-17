import { ChevronDown, ChevronRight, Tags } from "lucide-react";
import * as React from "react";
import { useTranslation } from "react-i18next";
import { NavLink, useLocation, useSearchParams } from "react-router";
import { cn } from "@medclinic/web-ui/lib/utils";
import { useServiceDepartments, useServiceGroups } from "@/api/hooks";
import { CONSULTATION, departmentsList } from "@/features/catalog/departments";
import { DISCOUNTS } from "@/features/catalog/PriceListPage";

/**
 * "Narxlar" in the menu opens a dropdown of the price list's departments (owner, 2026-12-17): Konsultatsiyalar,
 * Laboratoriya, the Admin's own (Fizioterapiya, UZI, ...), other services and the discounts. It is open while a price
 * page is shown; a click on "Narxlar" opens or closes it.
 */
export function PricesNav({ itemClass }: { itemClass: (active: boolean) => string }) {
  const { t } = useTranslation();
  const location = useLocation();
  const [params] = useSearchParams();
  const onPrices = location.pathname === "/prices";
  const [open, setOpen] = React.useState(onPrices);
  React.useEffect(() => {
    if (onPrices) setOpen(true);
  }, [onPrices]);
  const groups = useServiceGroups();
  const own = useServiceDepartments();
  const current = onPrices ? (params.get("d") ?? CONSULTATION) : null;
  const items = [
    ...departmentsList(own.data ?? [], groups.data ?? [], t).map((d) => ({ key: d.key, label: d.label })),
    { key: DISCOUNTS, label: t("catalog.discounts") },
  ];
  const Chevron = open ? ChevronDown : ChevronRight;
  return (
    <div className="shrink-0">
      <button type="button" aria-expanded={open} onClick={() => setOpen((o) => !o)} className={cn(itemClass(onPrices && !open), "w-full")}>
        <Tags className="size-[18px]" aria-hidden />
        <span className="flex-1 text-left">{t("nav.priceList")}</span>
        <Chevron className="size-4 text-muted-foreground" aria-hidden />
      </button>
      {open && (
        <div className="ml-6 mt-0.5 flex flex-col gap-0.5 border-l border-border pl-2">
          {items.map((item) => (
            <NavLink
              key={item.key}
              to={`/prices?d=${encodeURIComponent(item.key)}`}
              className={cn(
                "truncate rounded-md px-3 py-1.5 text-sm transition-colors",
                current === item.key ? "bg-primary/12 font-medium text-primary" : "text-foreground/80 hover:bg-muted",
              )}
            >
              {item.label}
            </NavLink>
          ))}
        </div>
      )}
    </div>
  );
}
