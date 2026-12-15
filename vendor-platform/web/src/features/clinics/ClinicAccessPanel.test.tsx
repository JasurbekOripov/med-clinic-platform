import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { AccountAccess, Clinic } from "@/api/types";
import i18n from "@/i18n";
import { ClinicAccessPanel } from "./ClinicAccessPanel";

function respond(status: number, body: unknown) {
  return Promise.resolve(new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } }));
}

const clinic = { id: "c1", status: "ACTIVE", code: "CL-0001", name: "Shifo Med" } as Clinic;

const ownerChange: AccountAccess = {
  account: "OWNER",
  commandId: "cmd1",
  state: "PENDING",
  issuedAt: "2026-12-15T05:00:00Z",
  expiresAt: "2027-01-14T05:00:00Z",
  branches: [
    { branchId: "b1", branchCode: "CL-0001-01", branchName: "Markaziy", state: "APPLIED", login: "owner", reportedAt: "2026-12-15T05:01:00Z" },
    { branchId: "b2", branchCode: "CL-0001-02", branchName: "Chilonzor", state: "REJECTED", code: "vendor_access.no_owner", reportedAt: "2026-12-15T05:01:00Z" },
  ],
};

describe("ClinicAccessPanel", () => {
  const fetchMock = vi.fn<typeof fetch>();
  const posted: unknown[] = [];

  beforeEach(async () => {
    vi.stubGlobal("fetch", fetchMock);
    document.cookie = "XSRF-TOKEN=t; path=/";
    await i18n.changeLanguage("en");
    fetchMock.mockImplementation((input, init) => {
      const url = String(input);
      if (url.endsWith("/auth/me")) return respond(200, { permissions: ["CLINIC_VIEW", "CLINIC_ACCESS_MANAGE"] });
      if (url.endsWith("/access/passwords")) {
        posted.push(JSON.parse(String(init?.body)));
        return respond(201, { ...ownerChange, account: "VENDOR_SUPPORT", branches: [] });
      }
      if (url.endsWith("/access")) return respond(200, [ownerChange]);
      return respond(404, { code: "common.not_found" });
    });
  });

  afterEach(async () => {
    vi.unstubAllGlobals();
    fetchMock.mockReset();
    posted.length = 0;
    await i18n.changeLanguage("uz-Latn");
  });

  function renderPanel() {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    render(
      <QueryClientProvider client={client}>
        <ClinicAccessPanel clinic={clinic} />
      </QueryClientProvider>,
    );
  }

  it("shows each branch server's result, with the reason when one refused", async () => {
    renderPanel();

    expect(await screen.findByText("On its way")).toBeInTheDocument();
    const rows = screen.getAllByRole("row");
    expect(within(rows.find((r) => r.textContent?.includes("Markaziy"))!).getByText("owner")).toBeInTheDocument();
    expect(screen.getByText("The clinic has no active Admin.")).toBeInTheDocument();
    expect(screen.getByText("Not set from the vendor platform yet.")).toBeInTheDocument();
  });

  it("sends nothing until both passwords match, then sends the account and the password", async () => {
    renderPanel();
    const buttons = await screen.findAllByRole("button", { name: "Set password" });
    await userEvent.click(buttons[1]!); // vendor superadmin

    const dialog = await screen.findByRole("dialog");
    expect(within(dialog).getByText("At least 8 characters")).toBeInTheDocument();
    await userEvent.type(within(dialog).getByLabelText("New password"), "Super-123");
    await userEvent.type(within(dialog).getByLabelText("Repeat password"), "Super-124");
    await userEvent.click(within(dialog).getByRole("button", { name: "Set password" }));
    expect(await within(dialog).findByText("Passwords do not match")).toBeInTheDocument();
    expect(posted).toEqual([]);

    await userEvent.clear(within(dialog).getByLabelText("Repeat password"));
    await userEvent.type(within(dialog).getByLabelText("Repeat password"), "Super-123");
    await userEvent.click(within(dialog).getByRole("button", { name: "Set password" }));

    await vi.waitFor(() => expect(posted).toEqual([{ account: "VENDOR_SUPPORT", password: "Super-123" }]));
    await vi.waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(await screen.findByText("On its way")).toBeInTheDocument(); // reloaded after the change
  });
});
