import { NextRequest, NextResponse } from "next/server";
import {
  AUTH_COOKIE_NAME,
  BFF_PROXY_HEADER,
  UPSTREAM_TIMEOUT_MS,
  authCookieOptions,
  getBackendBaseUrl,
  isSelfProxyLoop,
  isUpstreamSameOrigin,
} from "@/lib/server-env";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";

export async function POST(request: NextRequest) {
  const backendBaseUrl = getBackendBaseUrl();

  if (isSelfProxyLoop(request) || isUpstreamSameOrigin(request, backendBaseUrl)) {
    console.error(
      `[auth/register] Misconfiguration: upstream backend (${backendBaseUrl}) points to the frontend origin itself. Set API_BASE_URL=http://127.0.0.1:8080 in server env.`
    );
    return NextResponse.json(
      {
        code: "BACKEND_UNAVAILABLE",
        message: "We are unable to reach the registration service right now. Please try again shortly.",
      },
      { status: 503 }
    );
  }

  try {
    const body = await request.text();
    const upstream = await fetch(`${backendBaseUrl}/api/auth/register`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        [BFF_PROXY_HEADER]: "1",
      },
      body,
      cache: "no-store",
      signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS),
    });

    const rawText = await upstream.text();
    let data: Record<string, unknown> = {};
    if (rawText) {
      try {
        data = JSON.parse(rawText) as Record<string, unknown>;
      } catch {
        console.error(`[auth/register] Non-JSON upstream response (status ${upstream.status})`);
        return NextResponse.json(
          {
            code: "BACKEND_UNAVAILABLE",
            message: "We are unable to connect right now. Please try again shortly.",
          },
          { status: 503 }
        );
      }
    }

    if (!upstream.ok) {
      return NextResponse.json(data, { status: upstream.status });
    }

    const { token, expiresIn, ...user } = data as {
      token?: string;
      expiresIn?: number;
      userId: string;
      actorId: string;
      name?: string;
      email: string;
      role: string;
    };

    if (!token || typeof token !== "string") {
      console.error("[auth/register] Upstream response missing authentication token");
      return NextResponse.json(
        {
          code: "BACKEND_UNAVAILABLE",
          message: "Unable to complete registration right now. Please try again shortly.",
        },
        { status: 502 }
      );
    }

    const response = NextResponse.json({ user }, { status: 201 });
    response.cookies.set(AUTH_COOKIE_NAME, token, authCookieOptions(expiresIn ?? 86400, request));
    return response;
  } catch (err) {
    console.error(`[auth/register] upstream error targeting ${backendBaseUrl}:`, err);
    return NextResponse.json(
      {
        code: "BACKEND_UNAVAILABLE",
        message: "We are unable to connect right now. Please try again shortly.",
      },
      { status: 503 }
    );
  }
}
