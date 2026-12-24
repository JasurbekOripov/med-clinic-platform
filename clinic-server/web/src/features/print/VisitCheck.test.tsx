import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import type { PrintSettings, Visit } from "@/api/types";
import { VisitCheck } from "./VisitCheck";

const visit: Visit = {
  id: "v1",
  visitNo: 1234,
  dayNo: 14,
  patientId: "pt",
  items: [
    {
      id: "i1", serviceId: "s1", serviceName: "Qon tahlili", groupName: "Laboratoriya", price: 45000, discount: 0, amount: 45000,
      status: "UNPAID", allowed: false, createdAt: "2026-12-24T05:00:00Z",
    },
  ],
  total: 45000,
  paid: 0,
  unpaid: 45000,
  createdAt: "2026-12-24T05:00:00Z",
  version: 0,
};

const clinic: PrintSettings = { name: "Shifo Med", hasLogo: false };

describe("VisitCheck", () => {
  it("shows the number of the day and the visit number", () => {
    render(<VisitCheck visit={visit} patient={undefined} slips={[]} clinic={clinic} />);
    expect(screen.getByText("14")).toBeInTheDocument();
    expect(screen.getByText("№ 1234")).toBeInTheDocument();
    expect(screen.queryByTestId("map-qr")).not.toBeInTheDocument();
  });

  it("prints the clinic's map link as a QR code when the Admin set one", async () => {
    render(<VisitCheck visit={visit} patient={undefined} slips={[]} clinic={{ ...clinic, mapUrl: "https://yandex.uz/maps/?ll=65.78%2C38.84" }} />);
    const qr = await screen.findByTestId("map-qr");
    expect(qr.querySelector("svg")).not.toBeNull();
  });
});
