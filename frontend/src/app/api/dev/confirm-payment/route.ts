import crypto from "crypto";
import { NextRequest, NextResponse } from "next/server";
import {
  BFF_PROXY_HEADER,
  UPSTREAM_TIMEOUT_MS,
  getBackendBaseUrl,
  isSelfProxyLoop,
  isUpstreamSameOrigin,
} from "@/lib/server-env";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";

/**
 * DEV / DEMO ONLY mock payment confirmation relay.
 * Signs the backend's exact HMAC-SHA256 webhook payload strictly on the server
 * so PAYMENT_WEBHOOK_SECRET is NEVER exposed to browser JavaScript.
 */
export async function POST(request: NextRequest) {
  const enabled = (process.env.ENABLE_MOCK_PAYMENT ?? "true").toLowerCase() === "true";
  if (!enabled) {
    return NextResponse.json(
      { code: "MOCK_PAYMENT_DISABLED", message: "Mock payment flow is disabled in this environment." },
      { status: 403 }
    );
  }

  const secret = process.env.PAYMENT_WEBHOOK_SECRET;
  if (!secret) {
    return NextResponse.json(
      {
        code: "WEBHOOK_SECRET_MISSING",
        message: "Server env PAYMENT_WEBHOOK_SECRET is not configured for mock payment confirmation.",
      },
      { status: 500 }
    );
  }

  const body = (await request.json().catch(() => null)) as { order_id?: string; amount?: number } | null;
  if (!body?.order_id || typeof body.amount !== "number" || body.amount <= 0) {
    return NextResponse.json(
      { code: "INVALID_REQUEST", message: "Valid order_id and positive amount are required." },
      { status: 400 }
    );
  }

  const eventId = `evt_web_${crypto.randomUUID()}`;
  const rawPayload = JSON.stringify({
    id: eventId,
    type: "payment.succeeded",
    data: {
      order_id: body.order_id,
      amount: Number(body.amount.toFixed(2)),
    },
  });

  const timestamp = Math.floor(Date.now() / 1000);
  const digest = crypto.createHmac("sha256", secret).update(`${timestamp}.${rawPayload}`).digest("hex");
  const signatureHeader = `t=${timestamp},v1=${digest}`;

  const backendBaseUrl = getBackendBaseUrl();
  if (isSelfProxyLoop(request) || isUpstreamSameOrigin(request, backendBaseUrl)) {
    console.error(
      `[dev/confirm-payment] Misconfiguration: upstream backend (${backendBaseUrl}) points to the frontend origin itself.`
    );
    return NextResponse.json(
      { code: "BACKEND_UNAVAILABLE", message: "We are unable to connect right now. Please try again shortly." },
      { status: 503 }
    );
  }

  try {
    const upstream = await fetch(`${backendBaseUrl}/api/payments/webhook`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-Signature": signatureHeader,
        [BFF_PROXY_HEADER]: "1",
      },
      body: rawPayload,
      cache: "no-store",
      signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS),
    });

    const data = await upstream.json().catch(() => ({}));
    return NextResponse.json(data, { status: upstream.status });
  } catch {
    return NextResponse.json(
      { code: "BACKEND_UNAVAILABLE", message: "Unable to send webhook to Tomato Live backend." },
      { status: 503 }
    );
  }
}
