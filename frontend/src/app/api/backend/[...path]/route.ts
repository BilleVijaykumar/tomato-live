import { NextRequest, NextResponse } from "next/server";
import {
  AUTH_COOKIE_NAME,
  BFF_PROXY_HEADER,
  UPSTREAM_TIMEOUT_MS,
  getBackendBaseUrl,
  isSelfProxyLoop,
  isUpstreamSameOrigin,
} from "@/lib/server-env";

export const dynamic = "force-dynamic";
export const runtime = "nodejs";

async function proxy(request: NextRequest, context: { params: Promise<{ path: string[] }> }) {
  const { path } = await context.params;
  const subPath = path.join("/");
  const search = request.nextUrl.search;
  const backendBaseUrl = getBackendBaseUrl();
  const targetUrl = `${backendBaseUrl}/api/${subPath}${search}`;

  if (isSelfProxyLoop(request) || isUpstreamSameOrigin(request, backendBaseUrl)) {
    console.error(
      `[api/backend] Misconfiguration: upstream backend (${backendBaseUrl}) points to the frontend origin itself. Set API_BASE_URL=http://127.0.0.1:8080 in server env.`
    );
    return NextResponse.json(
      {
        code: "BACKEND_UNAVAILABLE",
        message: "We are unable to connect right now. Please try again shortly.",
      },
      { status: 503 }
    );
  }

  const headers = new Headers();
  const token = request.cookies.get(AUTH_COOKIE_NAME)?.value;
  if (token) {
    headers.set("Authorization", `Bearer ${token}`);
  }
  headers.set(BFF_PROXY_HEADER, "1");

  const forwardHeaders = ["content-type", "idempotency-key", "accept"];
  for (const name of forwardHeaders) {
    const val = request.headers.get(name);
    if (val) headers.set(name, val);
  }

  const isSse =
    request.headers.get("accept")?.includes("text/event-stream") || subPath.endsWith("/track");

  const init: RequestInit = {
    method: request.method,
    headers,
    cache: "no-store",
    ...(isSse ? {} : { signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS) }),
  };

  if (request.method !== "GET" && request.method !== "HEAD") {
    init.body = await request.text();
  }

  try {
    const upstream = await fetch(targetUrl, init);

    if (isSse && upstream.ok && upstream.body) {
      return new Response(upstream.body, {
        status: upstream.status,
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-cache, no-transform",
          Connection: "keep-alive",
          "X-Accel-Buffering": "no",
        },
      });
    }

    if (upstream.status === 204) {
      return new NextResponse(null, { status: 204 });
    }

    const bodyText = await upstream.text();
    const resHeaders = new Headers();
    const contentType = upstream.headers.get("content-type");
    if (contentType) resHeaders.set("Content-Type", contentType);
    const replay = upstream.headers.get("idempotent-replay");
    if (replay) resHeaders.set("Idempotent-Replay", replay);

    return new NextResponse(bodyText, {
      status: upstream.status,
      headers: resHeaders,
    });
  } catch (err) {
    console.error(`[api/backend] ${request.method} ${targetUrl} failed:`, err);
    return NextResponse.json(
      { code: "BACKEND_UNAVAILABLE", message: "Unable to reach Tomato Live backend API." },
      { status: 503 }
    );
  }
}

export const GET = proxy;
export const POST = proxy;
export const PUT = proxy;
export const PATCH = proxy;
export const DELETE = proxy;
