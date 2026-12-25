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

export async function GET(request: NextRequest) {
  const token = request.cookies.get(AUTH_COOKIE_NAME)?.value;
  if (!token) {
    return NextResponse.json({ authenticated: false, user: null });
  }

  const backendBaseUrl = getBackendBaseUrl();
  if (isSelfProxyLoop(request) || isUpstreamSameOrigin(request, backendBaseUrl)) {
    console.error(
      `[auth/session] Misconfiguration: upstream backend (${backendBaseUrl}) points to the frontend origin itself. Set API_BASE_URL=http://127.0.0.1:8080 in server env.`
    );
    return NextResponse.json({ authenticated: false, user: null });
  }

  try {
    const upstream = await fetch(`${backendBaseUrl}/api/auth/me`, {
      headers: {
        Authorization: `Bearer ${token}`,
        [BFF_PROXY_HEADER]: "1",
      },
      cache: "no-store",
      signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS),
    });

    if (!upstream.ok) {
      const response = NextResponse.json({ authenticated: false, user: null });
      if (upstream.status === 401 || upstream.status === 403) {
        response.cookies.set(AUTH_COOKIE_NAME, "", authCookieOptions(0, request));
      }
      return response;
    }

    const user = await upstream.json().catch(() => null);
    if (!user) {
      return NextResponse.json({ authenticated: false, user: null });
    }
    return NextResponse.json({ authenticated: true, user });
  } catch (err) {
    console.error(`[auth/session] upstream error targeting ${backendBaseUrl}:`, err);
    return NextResponse.json({ authenticated: false, user: null });
  }
}
