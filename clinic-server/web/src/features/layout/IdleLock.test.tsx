import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { createMemoryRouter, RouterProvider } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { IdleLock } from "./IdleLock";

const me = {
  id: "1", login: "dilnoza", fullName: "Karimova Dilnoza", roleId: "r", roleTemplate: "RECEPTION", roleName: null,
  permissions: [], mustChangePassword: false, locked: false,
};

function renderLock(who: typeof me) {
  const client = new QueryClient();
  client.setQueryData(["settings", "public"], { name: "Shifo", hasLogo: false, idleLockMinutes: 1 });
  const router = createMemoryRouter([{ path: "/", element: <IdleLock me={who} /> }]);
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  );
}

describe("IdleLock", () => {
  let fetchMock: ReturnType<typeof vi.fn<(url: RequestInfo | URL, init?: RequestInit) => Promise<Response>>>;

  beforeEach(() => {
    vi.useFakeTimers();
    fetchMock = vi.fn((_url: RequestInfo | URL, _init?: RequestInit) => Promise.resolve(new Response(JSON.stringify({ name: "Shifo", hasLogo: false, idleLockMinutes: 1 }), { status: 200 })));
    vi.stubGlobal("fetch", fetchMock);
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it("locks after the idle time, activity postpones it, and tells the server", async () => {
    renderLock(me);

    act(() => vi.advanceTimersByTime(50_000));
    fireEvent.keyDown(window, { key: "a" });
    act(() => vi.advanceTimersByTime(50_000));
    expect(screen.queryByText("Ekran qulflangan")).toBeNull();

    act(() => vi.advanceTimersByTime(15_000));
    expect(screen.getByText("Ekran qulflangan")).toBeInTheDocument();
    expect(screen.getByText("Karimova Dilnoza")).toBeInTheDocument();
    await vi.waitFor(() => expect(fetchMock.mock.calls.some(([url]) => String(url).includes("/api/v1/auth/lock"))).toBe(true));
  });

  it("a reload of a locked session starts on the lock screen", () => {
    renderLock({ ...me, locked: true });
    expect(screen.getByText("Ekran qulflangan")).toBeInTheDocument();
  });
});
