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
    fetchMock = vi.fn((_url: RequestInfo | URL, _init?: RequestInit) => Promise.resolve(new Response(JSON.stringify(me), { status: 200 })));
    vi.stubGlobal("fetch", fetchMock);
    window.localStorage.clear();
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.unstubAllGlobals();
  });

  it("never locks by itself, however long nobody touches the computer", () => {
    renderLock(me);
    act(() => vi.advanceTimersByTime(8 * 60 * 60_000));
    expect(screen.queryByText("Ekran qulflangan")).toBeNull();
    expect(fetchMock.mock.calls.some(([url]) => String(url).includes("/api/v1/auth/lock"))).toBe(false);
  });

  it("what an older version remembered in this browser no longer locks anyone", () => {
    window.localStorage.setItem("clinic.screenLockedBy", me.id);
    renderLock(me);
    expect(screen.queryByText("Ekran qulflangan")).toBeNull();
  });

  it("a session the server reports as locked shows the lock screen and unlocks with the password", async () => {
    renderLock({ ...me, locked: true });
    expect(screen.getByText("Ekran qulflangan")).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText("Parol"), { target: { value: "Secret-1" } });
    fireEvent.submit(screen.getByLabelText("Parol").closest("form")!);
    await vi.waitFor(() => expect(screen.queryByText("Ekran qulflangan")).toBeNull());
  });
});
