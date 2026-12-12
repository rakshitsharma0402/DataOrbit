import type { Problem } from './types.ts';

/** A failed /api/v2 request: the problem document, or a network failure (status 0). */
export class ApiError extends Error {
  readonly status: number;
  readonly problem: Problem | null;
  readonly retryAfterSeconds: number | null;

  constructor(status: number, problem: Problem | null, retryAfterSeconds: number | null = null) {
    super(problem?.code ?? (status === 0 ? 'NETWORK' : `HTTP_${String(status)}`));
    this.name = 'ApiError';
    this.status = status;
    this.problem = problem;
    this.retryAfterSeconds = retryAfterSeconds;
  }

  /** The stable error code, or {@code NETWORK} when the server could not be reached. */
  get code(): string {
    return this.message;
  }
}

/** Called when a request answers 401: the session ended or never existed. */
type UnauthenticatedHandler = (code: string) => void;

const UNSAFE = new Set(['POST', 'PUT', 'PATCH', 'DELETE']);

/**
 * The /api/v2 client (specification 05). Requests go to the page's own origin with the session
 * cookie; unsafe methods send the session's CSRF token, and every POST sends a fresh
 * Idempotency-Key, so resending after a lost response is safe. Errors are {@link ApiError}s built
 * from the problem document; a 401 also notifies the session, which returns to the login page.
 */
export class ApiClient {
  private csrfToken: string | null = null;
  private onUnauthenticated: UnauthenticatedHandler = () => undefined;

  constructor(private readonly fetchFn: typeof fetch = (...args) => fetch(...args)) {}

  setCsrfToken(token: string | null): void {
    this.csrfToken = token;
  }

  setUnauthenticatedHandler(handler: UnauthenticatedHandler): void {
    this.onUnauthenticated = handler;
  }

  get<T>(path: string): Promise<T> {
    return this.request<T>('GET', path);
  }

  post<T>(path: string, body?: unknown, idempotencyKey: string = crypto.randomUUID()): Promise<T> {
    return this.request<T>('POST', path, body, { 'Idempotency-Key': idempotencyKey });
  }

  delete<T = void>(path: string): Promise<T> {
    return this.request<T>('DELETE', path);
  }

  /** A JSON merge patch guarded by the resource's ETag ({@code If-Match}). */
  patch<T>(path: string, body: unknown, etag: string): Promise<T> {
    return this.request<T>('PATCH', path, body, { 'If-Match': etag, 'Content-Type': 'application/merge-patch+json' });
  }

  /**
   * Streams bytes as {@code application/octet-stream}. A byte upload is not replayed by key: after
   * a lost response the caller checks the list instead of resending (specification 05).
   */
  upload<T>(path: string, content: Blob, headers: Record<string, string> = {}): Promise<T> {
    return this.request<T>('POST', path, content, { 'Content-Type': 'application/octet-stream', ...headers });
  }

  /**
   * Sends a request. {@code quiet401} is for checking whether a session exists at start-up,
   * where a 401 is an answer, not an expiry.
   */
  async request<T>(
    method: string,
    path: string,
    body?: unknown,
    headers: Record<string, string> = {},
    quiet401 = false,
  ): Promise<T> {
    const all: Record<string, string> = { Accept: 'application/json', ...headers };
    if (body !== undefined && all['Content-Type'] === undefined) {
      all['Content-Type'] = 'application/json';
    }
    if (UNSAFE.has(method) && this.csrfToken !== null) {
      all['X-CSRF-Token'] = this.csrfToken;
    }
    let response: Response;
    try {
      response = await this.fetchFn(path, {
        method,
        headers: all,
        credentials: 'same-origin',
        ...(body === undefined ? {} : { body: body instanceof Blob ? body : JSON.stringify(body) }),
      });
    } catch {
      throw new ApiError(0, null);
    }
    if (response.ok) {
      if (response.status === 204) {
        return undefined as T;
      }
      return (await response.json()) as T;
    }
    const problem = await readProblem(response);
    const retryAfter = response.headers.get('Retry-After');
    const error = new ApiError(response.status, problem, retryAfter === null ? null : Number(retryAfter));
    if (response.status === 401 && !quiet401 && path !== '/api/v2/session') {
      this.onUnauthenticated(error.code);
    }
    throw error;
  }
}

async function readProblem(response: Response): Promise<Problem | null> {
  try {
    const value = (await response.json()) as unknown;
    return typeof value === 'object' && value !== null && typeof (value as Problem).code === 'string'
      ? (value as Problem)
      : null;
  } catch {
    return null;
  }
}
