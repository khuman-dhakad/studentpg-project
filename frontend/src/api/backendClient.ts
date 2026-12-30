import { ApiError } from '@/errors/ApiError';
import { ERROR_MESSAGES } from '@/errors/errorMessages';
import { SERVER_BACKEND_API_URL } from '@/constants/config';
import { applyTrustedProxyHeaders } from '@/lib/proxySecurity';


/* =========================================================
 * CONFIGURATION
 * ========================================================= */

const BACKEND_URL = SERVER_BACKEND_API_URL;
const NORMALIZED_BACKEND_URL = BACKEND_URL.replace(/\/+$/, '');

function extractSetCookies(response: Response): string[] {
  if (typeof response.headers?.getSetCookie === 'function') {
    return response.headers.getSetCookie().filter(Boolean);
  }

  const fallback = response.headers.get('set-cookie');
  return fallback ? [fallback] : [];
}

/* =========================================================
 * TYPES
 * ========================================================= */

interface RequestOptions extends RequestInit {
  token?: string;
  isMultipart?: boolean;
  onSetCookies?: (values: string[]) => void;
  next?: { revalidate?: number; tags?: string[] };
}


type ApiErrorPayload = {
  message?: string;
  error?: string;
  errors?: Record<string, string>;
};

/* =========================================================
 * SERVER-SIDE TOKEN RESOLUTION
 * ========================================================= */

async function resolveAuthToken(
  explicitToken?: string,
): Promise<string | undefined> {

  /*
   * Explicit token always has priority.
   */

  if (explicitToken) {
    return explicitToken;
  }


  /*
   * Never attempt to read HttpOnly cookies in the browser.
   */

  if (typeof window !== 'undefined') {
    return undefined;
  }


  try {

    const {
      getAuthToken,
    } = await import('@/auth/cookies');


    return await getAuthToken();

  } catch (error) {

    console.warn(
      'Unable to resolve authentication cookie on server.',
      error,
    );

    return undefined;
  }
}


/* =========================================================
 * RESPONSE PARSER
 * ========================================================= */

async function parseResponse<T>(
  response: Response,
): Promise<T> {

  /*
   * 204 No Content
   */

  if (response.status === 204) {
    return undefined as T;
  }


  const contentType =
    response.headers.get('content-type') || '';


  /*
   * Plain-text response
   */

  if (
    !contentType
      .toLowerCase()
      .includes('application/json')
  ) {

    const textPayload =
      await response.text();


    if (!response.ok) {

      throw new ApiError(
        textPayload ||
        ERROR_MESSAGES.GENERIC_ERROR,

        response.status,
        undefined,
        response.headers.get('retry-after') || undefined,
      );
    }


    return textPayload as unknown as T;
  }


  /*
   * JSON response
   */

const fallbackCopy = response.clone();
let jsonPayload: unknown;

try {
  jsonPayload = await response.json();
} catch {
  if (response.ok) {
    const rawText = await fallbackCopy.text();
    return rawText as unknown as T;
  }
  throw new ApiError(
    ERROR_MESSAGES.GENERIC_ERROR,
    response.status,
    undefined,
    response.headers.get('retry-after') || undefined,
  );
}

if (!response.ok) {
  const errorPayload = jsonPayload as ApiErrorPayload;

  throw new ApiError(
    errorPayload.message ||
    errorPayload.error ||
    ERROR_MESSAGES.GENERIC_ERROR,

    response.status,

    errorPayload.errors,
    response.headers.get('retry-after') || undefined,
  );
}

return jsonPayload as T;
}

/* =========================================================
 * BACKEND CLIENT
 * ========================================================= */

export const backendClient = {


  async request<T>(
    endpoint: string,
    options: RequestOptions = {},
  ): Promise<T> {


    const activeToken =
      await resolveAuthToken(
        options.token,
      );


    const normalizedEndpoint =
      endpoint.startsWith('/')
        ? endpoint
        : `/${endpoint}`;


    const url =
      `${NORMALIZED_BACKEND_URL}${normalizedEndpoint}`;


    const headers =
      new Headers(options.headers);


    /*
     * Attach server-to-server proxy auth secret + single validated X-Client-IP
     * and forward browser Origin/Referer/Sec-Fetch-Site/X-CSRF-Token/Cookie.
     * Never blindly relay raw X-Forwarded-For, X-Real-IP, or Forwarded headers.
     */
    if (typeof window === 'undefined') {
      try {
        const { headers: getHeaders } = await import('next/headers');
        const incomingHeaders = await getHeaders();
        applyTrustedProxyHeaders(incomingHeaders, headers);
      } catch {
        // Outside Next.js request context (e.g. during static build or unit test)
      }
    }

    /*
     * Authentication (prefer forwarding access_token cookie; only attach Bearer
     * when caller explicitly supplies a token such as SSR session validation).
     */
    if (options.token) {
      headers.set('Authorization', `Bearer ${options.token}`);
    } else if (activeToken && !headers.has('cookie')) {
      headers.set('Authorization', `Bearer ${activeToken}`);
    }


    /*
     * JSON content type.
     *
     * Never manually set Content-Type for FormData.
     */

    if (
      !options.isMultipart &&
      !headers.has('Content-Type') &&
      options.body !== undefined
    ) {

      headers.set(
        'Content-Type',
        'application/json',
      );
    }


    /*
     * Accept JSON by default.
     */

    if (!headers.has('Accept')) {

      headers.set(
        'Accept',
        'application/json',
      );
    }


    try {

      const { onSetCookies, ...fetchOptions } = options;
      const fetchInit: RequestInit = {
        ...fetchOptions,
        headers,
      };
      if (options.cache) {
        fetchInit.cache = options.cache;
      } else if (!options.next) {
        fetchInit.cache = 'no-store';
      }
      const response = await fetch(url, fetchInit);

      if (onSetCookies) {
        onSetCookies(extractSetCookies(response));
      }

      /*
       * Authentication failures
       */

      if (response.status === 401) {

        throw new ApiError(
          ERROR_MESSAGES.UNAUTHORIZED,
          401,
        );
      }


      if (response.status === 403) {

        throw new ApiError(
          ERROR_MESSAGES.FORBIDDEN,
          403,
        );
      }


      return await parseResponse<T>(
        response,
      );


    } catch (error) {


      /*
       * Preserve application errors.
       */

      if (
        error instanceof ApiError
      ) {

        throw error;
      }


      /*
       * Network / transport error.
       */

      console.error(
        'Backend request failed:',
        error,
      );


      throw new ApiError(
        ERROR_MESSAGES.NETWORK_ERROR,
        500,
      );
    }
  },


  async get<T>(
    endpoint: string,
    options?: Omit<
      RequestOptions,
      'method' | 'body'
    >,
  ): Promise<T> {

    return this.request<T>(
      endpoint,
      {
        ...options,
        method: 'GET',
      },
    );
  },


  async post<T>(
    endpoint: string,
    body?: unknown,
    options?: Omit<
      RequestOptions,
      'method' | 'body'
    >,
  ): Promise<T> {


    const isMultipart =
      typeof FormData !== 'undefined' &&
      body instanceof FormData;


    return this.request<T>(
      endpoint,
      {
        ...options,

        method: 'POST',

        isMultipart,

        body:
          body === undefined
            ? undefined
            : isMultipart
              ? body
              : JSON.stringify(body),
      },
    );
  },

  async postWithSetCookie<T>(
    endpoint: string,
    body?: unknown,
    options?: Omit<RequestOptions, 'method' | 'body' | 'onSetCookies'>,
  ): Promise<{ data: T; setCookies: string[] }> {
    let setCookies: string[] = [];
    const data = await this.post<T>(endpoint, body, {
      ...options,
      onSetCookies: (values) => {
        setCookies = values;
      },
    });
    return { data, setCookies };
  },

  async requestRaw(
    endpoint: string,
    options: RequestOptions = {},
  ): Promise<Response> {
    const activeToken = await resolveAuthToken(options.token);
    const normalizedEndpoint = endpoint.startsWith('/') ? endpoint : `/${endpoint}`;
    const url = `${NORMALIZED_BACKEND_URL}${normalizedEndpoint}`;
    const headers = new Headers(options.headers);

    if (typeof window === 'undefined') {
      try {
        const { headers: getHeaders } = await import('next/headers');
        const incomingHeaders = await getHeaders();
        applyTrustedProxyHeaders(incomingHeaders, headers);
      } catch {
        // Outside Next.js request context
      }
    }

    if (options.token) {
      headers.set('Authorization', `Bearer ${options.token}`);
    } else if (activeToken && !headers.has('cookie')) {
      headers.set('Authorization', `Bearer ${activeToken}`);
    }

    const { onSetCookies, ...fetchOptions } = options;
    const response = await fetch(url, {
      ...fetchOptions,
      headers,
      cache: 'no-store',
    });

    if (onSetCookies) {
      onSetCookies(extractSetCookies(response));
    }

    return response;
  },


  async put<T>(
    endpoint: string,
    body?: unknown,
    options?: Omit<
      RequestOptions,
      'method' | 'body'
    >,
  ): Promise<T> {


    const isMultipart =
      typeof FormData !== 'undefined' &&
      body instanceof FormData;


    return this.request<T>(
      endpoint,
      {
        ...options,

        method: 'PUT',

        isMultipart,

        body:
          body === undefined
            ? undefined
            : isMultipart
              ? body
              : JSON.stringify(body),
      },
    );
  },


  async patch<T>(
    endpoint: string,
    body?: unknown,
    options?: Omit<
      RequestOptions,
      'method' | 'body'
    >,
  ): Promise<T> {
    const isMultipart =
      typeof FormData !== 'undefined' &&
      body instanceof FormData;

    return this.request<T>(
      endpoint,
      {
        ...options,
        method: 'PATCH',
        isMultipart,
        body:
          body === undefined
            ? undefined
            : isMultipart
              ? body
              : JSON.stringify(body),
      },
    );
  },


  async delete<T>(
    endpoint: string,
    options?: Omit<
      RequestOptions,
      'method'
    >,
  ): Promise<T> {

    return this.request<T>(
      endpoint,
      {
        ...options,
        method: 'DELETE',
      },
    );
  },
};