/**
 * Paying Guest (PG) accommodation data types.
 */

import type { OwnerProfile } from './owner.types';

export interface OwnerSummary {
  id: string;
  name: string;
  phone: string;
  whatsappNumber: string;
  verified: boolean;
}


// =======================================================
// PG IMAGE
// =======================================================

export interface PGImage {

  id?: string;

  publicId?: string;

  url: string;

}


export type PropertyType = 'PG' | 'ROOM' | 'FLAT';

export type RoomTypeValue = 'SINGLE' | 'DOUBLE' | 'TRIPLE' | 'FOUR_SHARING';

export interface RoomPriceEntry {
  roomType: RoomTypeValue;
  rent: number;
}

// =======================================================
// PG
// =======================================================


export interface PG {

  id: string;
  version?: number | null;
  createdAt?: string;

updatedAt?: string;

  ownerId: string;
  
owner?: OwnerSummary | OwnerProfile | null;
  


  // =====================================================
  // BASIC INFORMATION
  // =====================================================

  pgName: string;

  description: string;


  // =====================================================
  // LOCATION
  // =====================================================

  address: string;

  landmark?: string;

  city: string;

  state: string;

  pincode: string;


  // =====================================================
  // RENTAL INFORMATION
  // =====================================================

  rent: number;

  securityDeposit?: number;

  noticePeriod?: string;


  // =====================================================
  // PG CATEGORY
  // =====================================================

  category?: string;

  gender:
  | 'MALE'
  | 'FEMALE'
  | 'UNISEX';
  roomType: string;

  propertyType?: PropertyType;

  roomPricing?: RoomPriceEntry[];

  isFeatured?: boolean;

  featuredUntil?: string | null;

  published?: boolean;

  ownerName?: string;

  ownerPhone?: string;

  ownerMaskedAadhaar?: string;

  ownerVerificationStatus?: string;


  // =====================================================
  // AMENITIES
  // =====================================================

  foodAvailable: boolean;

  wifiAvailable: boolean;

  parkingAvailable: boolean;

  laundryAvailable: boolean;

  acAvailable: boolean;

  powerBackup: boolean;


  // =====================================================
  // MODERATION
  // =====================================================

  approvalStatus:
    | 'PENDING'
    | 'APPROVED'
    | 'REJECTED';

  approvedBy?: string;

  approvedAt?: string;

  rejectedBy?: string;

  rejectedAt?: string;

  rejectionReason?: string;


  // =====================================================
  // IMAGES
  // =====================================================

  images: PGImage[];

}


// =======================================================
// SEARCH SUGGESTION
// =======================================================

export interface PGSuggestion {

  _id: string;

  pgName: string;

  address: string;

  city: string;

  state: string;

}


// =======================================================
// PG FILTER PARAMS
// =======================================================

export interface PGFilterParams {

  city?: string;

  maxRent?: number;

  minRent?: number;


 category?: string;


  wifi?: boolean;

  food?: boolean;

  parking?: boolean;

  laundry?: boolean;

  ac?: boolean;

  powerBackup?: boolean;

  gender?: 'MALE' | 'FEMALE' | 'UNISEX';

  roomType?: string;


  page?: number;

  size?: number;


  sortBy?: string;

  direction?:
    | 'asc'
    | 'desc';

}