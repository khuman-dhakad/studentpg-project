/**
 * Centralized backend endpoint contract.
 *
 * These endpoints MUST match Spring Boot controller mappings.
 */

export const BACKEND_ENDPOINTS = {
  /* =========================================================
   * AUTHENTICATION
   * ========================================================= */

  AUTH: {
    CSRF: "/api/auth/csrf",
    LOGIN: "/api/auth/login",
    LOGOUT: "/api/auth/logout",
    SESSION: "/api/auth/session",
  },

  /* =========================================================
   * OWNER
   * ========================================================= */

  OWNERS: {
    REGISTER: "/api/owners/register",

    VERIFY_REGISTRATION: "/api/owners/verify-registration",

    RESEND_REGISTRATION_OTP: "/api/owners/resend-registration-otp",

    PROFILE: "/api/owners/profile",

    VERIFY_EMAIL_CHANGE: "/api/owners/verify-email-change",

    CHANGE_PASSWORD: "/api/owners/change-password",

    FORGOT_PASSWORD: "/api/owners/forgot-password",

    RESET_PASSWORD: "/api/owners/reset-password",

    PROFILE_IMAGE: "/api/owners/profile-image",

    VERIFICATION: "/api/owners/verification",
  },

  /* =========================================================
   * OWNER PG MANAGEMENT
   * ========================================================= */

  PGS: {
    OWNER_LISTINGS: "/api/owner/pgs",

    UPLOAD_IMAGE: "/api/owner/pgs/images/upload",

    DELETE_UNASSIGNED_IMAGE: (publicId: string) =>
      `/api/owner/pgs/images/unassigned?publicId=${encodeURIComponent(publicId)}`,

    BY_ID: (id: string) =>
      `/api/owner/pgs/${encodeURIComponent(id)}`,

    IMAGES: (id: string) =>
      `/api/owner/pgs/${encodeURIComponent(id)}/images`,
  },

  /* =========================================================
   * STUDENT
   * ========================================================= */

  STUDENT: {
    PGS: "/api/student/pgs",

    BY_ID: (id: string) =>
      `/api/student/pgs/${encodeURIComponent(id)}`,

    SEARCH_CITY: "/api/student/pgs/search",

    SEARCH_GENDER: "/api/student/pgs/search/gender",

    SEARCH_RENT: "/api/student/pgs/search/rent",

    FILTER: "/api/student/pgs/filter",

    SEARCH_SUGGESTIONS:
      "/api/student/pgs/search-suggestions",
  },

  /* =========================================================
   * ADMIN
   * ========================================================= */

  ADMIN: {
    PENDING_PGS: "/api/admin/pgs/pending",

    STATS: "/api/admin/pgs/stats",

    DASHBOARD_OVERVIEW: "/api/admin/pgs/dashboard-overview",

    PGS: "/api/admin/pgs",

    BY_ID: (id: string) =>
      `/api/admin/pgs/${encodeURIComponent(id)}`,

    PUBLISH_PG: (id: string) =>
      `/api/admin/pgs/${encodeURIComponent(id)}/publish`,

    FEATURED_PG: (id: string) =>
      `/api/admin/pgs/${encodeURIComponent(id)}/featured`,

    APPROVE_PG: (id: string) =>
      `/api/admin/pgs/${encodeURIComponent(id)}/approve`,

    REJECT_PG: (id: string) =>
      `/api/admin/pgs/${encodeURIComponent(id)}/reject`,

    SUGGESTIONS: "/api/admin/pgs/suggestions",

    OWNER_VERIFICATIONS: "/api/admin/owner-verifications",

    OWNER_VERIFICATION_DOCUMENT: (id: string) =>
      `/api/admin/owner-verifications/${encodeURIComponent(id)}/document`,

    APPROVE_OWNER_VERIFICATION: (id: string) =>
      `/api/admin/owner-verifications/${encodeURIComponent(id)}/approve`,

    REJECT_OWNER_VERIFICATION: (id: string) =>
      `/api/admin/owner-verifications/${encodeURIComponent(id)}/reject`,
  },

  /* =========================================================
   * GLOBAL SEARCH
   * ========================================================= */

  SEARCH: {
    TEXT: "/api/search",
  },

  /* =========================================================
   * FRONTEND APP ROUTES
   * ========================================================= */

  APP_API: {
    CONTACT: "/api/contact",
    CAPTCHA: "/api/public/captcha",
    REPORT_ISSUE: "/api/report-issue",
  },
} as const;