// JSON responses, errors and CORS.

export const CORS_HEADERS = {
  "access-control-allow-origin": "*",
  "access-control-allow-methods": "GET, OPTIONS",
  "access-control-allow-headers": "content-type",
  "access-control-max-age": "86400",
};

export function json(body: unknown, status = 200, headers: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store", ...headers },
  });
}

/** An error the client caused or should know about, sent as {error, message}. */
export class HttpError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly extra: Record<string, unknown> = {},
  ) {
    super(message);
  }
}

export function errorResponse(e: HttpError): Response {
  const headers: Record<string, string> = {};
  if (e.status === 429 && typeof e.extra.retryAfter === "number") {
    headers["retry-after"] = String(e.extra.retryAfter);
  }
  return json({ error: e.code, message: e.message, ...e.extra }, e.status, headers);
}

export const MAX_BODY_BYTES = 32 * 1024;

export async function readJsonObject(req: Request): Promise<Record<string, unknown>> {
  const text = await req.text();
  if (text.length > MAX_BODY_BYTES) throw new HttpError(413, "too_large", "Request body is too large.");
  let body: unknown;
  try {
    body = JSON.parse(text);
  } catch {
    throw new HttpError(400, "bad_json", "Request body is not valid JSON.");
  }
  if (!body || typeof body !== "object" || Array.isArray(body)) {
    throw new HttpError(400, "bad_json", "Request body must be a JSON object.");
  }
  return body as Record<string, unknown>;
}

export function bad(message: string): HttpError {
  return new HttpError(400, "bad_request", message);
}
