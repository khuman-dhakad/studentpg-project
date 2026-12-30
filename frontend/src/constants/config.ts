/**
 * Business and technical system boundary definitions.
 */
const GENDER_VALUES = ["MALE", "FEMALE", "UNISEX"] as const;

export const CONFIG = {
  MIN_IMAGE_COUNT: 3,
  MAX_IMAGE_COUNT: 10,
  MAX_REPORT_IMAGES: 5,
  // ~3.72 MB per-file and aggregate file cap so multipart payloads fit inside Vercel's 4.5 MB body cap (our 4 MB proxy cap).
  MAX_IMAGE_SIZE_BYTES: 3_900_000,
  MAX_UPLOAD_REQUEST_BYTES: 4 * 1024 * 1024,

  GENDERS: [
    {
      value: GENDER_VALUES[0],
      label: "Boys"
    },
    {
      value: GENDER_VALUES[1],
      label: "Girls"
    },
    {
      value: GENDER_VALUES[2],
      label: "Unisex"
    }
  ] as const,

  PAGINATION_DEFAULT_SIZE: 10,

  PAGINATION_MAX_SIZE: 50,

} as const;

/**
 * Legacy fallback origin retained strictly for server-side backend requests.
 * Browser components MUST call same-origin /api/* routes (Option B) and must NOT import BACKEND_API_URL.
 */
export const BACKEND_API_URL =
  process.env.BACKEND_INTERNAL_URL ||
  process.env.NEXT_PUBLIC_API_URL ||
  'http://localhost:8080';

/**
 * Server-side API URL - Used exclusively in Server Components and Next.js /api/* proxy routes.
 */
export const SERVER_BACKEND_API_URL =
  process.env.BACKEND_INTERNAL_URL || BACKEND_API_URL;
