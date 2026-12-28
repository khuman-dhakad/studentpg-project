'use client';

import { useRouter } from 'next/navigation';
import { useState, ChangeEvent, FormEvent, useEffect } from 'react';
import Image from 'next/image';
import Link from 'next/link';
import { ROUTES } from '@/constants/routes';
import { CONFIG } from '@/constants/config';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { useSessionQuery } from '@/features/auth/api/authApi';
import { uploadImageToCloudinary } from '@/lib/cloudinary';
import type { PropertyType, RoomPriceEntry, RoomTypeValue } from '@/types/pg.types';
import {
  ShieldCheck,
  ArrowRight,
  ArrowLeft,
  Upload,
  CheckCircle2,
  Trash2,
  Pencil,
  Utensils,
  Wifi,
  Snowflake,
  Car,
  WashingMachine,
  BatteryCharging,
  HelpCircle,
  Building2,
  MapPin,
  Check,
  Home,
  DoorClosed,
} from 'lucide-react';

const STEPS = [
  { id: 1, label: '1. Details', desc: 'Property info, contact, Aadhaar, Bhopal address & room rents.' },
  { id: 2, label: '2. Amenities', desc: 'Select the facilities available at your property.' },
  { id: 3, label: '3. Photos', desc: `Upload at least ${CONFIG.MIN_IMAGE_COUNT} clear property photos.` },
  { id: 4, label: '4. Review', desc: 'Review and edit all details before submitting.' },
] as const;

const PROPERTY_TYPE_OPTIONS: Array<{ value: PropertyType; label: string; icon: typeof Building2 }> = [
  { value: 'PG', label: 'PG', icon: Building2 },
  { value: 'ROOM', label: 'Room', icon: DoorClosed },
  { value: 'FLAT', label: 'Flat', icon: Home },
];

const ROOM_TYPES: Array<{ value: RoomTypeValue; label: string; placeholder: string }> = [
  { value: 'SINGLE', label: 'Single Room (₹/month)', placeholder: 'e.g. 9000' },
  { value: 'DOUBLE', label: 'Double Sharing (₹/month)', placeholder: 'e.g. 6500' },
  { value: 'TRIPLE', label: 'Triple Sharing (₹/month)', placeholder: 'e.g. 5000' },
  { value: 'FOUR_SHARING', label: 'Four Sharing (₹/month)', placeholder: 'e.g. 4200' },
];

const AMENITY_OPTIONS = [
  { key: 'foodAvailable', label: 'Food / Meals', icon: Utensils },
  { key: 'wifiAvailable', label: 'Wi-Fi', icon: Wifi },
  { key: 'acAvailable', label: 'AC Rooms', icon: Snowflake },
  { key: 'parkingAvailable', label: 'Parking', icon: Car },
  { key: 'laundryAvailable', label: 'Laundry', icon: WashingMachine },
  { key: 'powerBackup', label: 'Power Backup', icon: BatteryCharging },
] as const;

type AmenityKey = (typeof AMENITY_OPTIONS)[number]['key'];

interface ImageObject {
  publicId: string;
  url: string;
}

interface AddPgFormState {
  pgName: string;
  propertyType: PropertyType;
  category: 'BOYS' | 'GIRLS' | 'CO_LIVING' | 'HOSTEL';
  gender: 'MALE' | 'FEMALE' | 'UNISEX';
  contactPhone: string;
  confirmContactPhone: string;
  aadhaarNumber: string;
  description: string;
  address: string;
  landmark: string;
  city: string;
  state: string;
  pincode: string;
  singleRent: string;
  doubleRent: string;
  tripleRent: string;
  fourSharingRent: string;
  securityDeposit: string;
  noticePeriod: string;
  foodAvailable: boolean;
  wifiAvailable: boolean;
  parkingAvailable: boolean;
  laundryAvailable: boolean;
  acAvailable: boolean;
  powerBackup: boolean;
}

const INITIAL_FORM: AddPgFormState = {
  pgName: '',
  propertyType: 'PG',
  category: 'HOSTEL',
  gender: 'MALE',
  contactPhone: '',
  confirmContactPhone: '',
  aadhaarNumber: '',
  description: '',
  address: '',
  landmark: '',
  city: 'Bhopal',
  state: 'Madhya Pradesh',
  pincode: '',
  singleRent: '',
  doubleRent: '',
  tripleRent: '',
  fourSharingRent: '',
  securityDeposit: '0',
  noticePeriod: '1 Month',
  foodAvailable: false,
  wifiAvailable: false,
  parkingAvailable: false,
  laundryAvailable: false,
  acAvailable: false,
  powerBackup: false,
};

function cleanPhone(value: string) {
  let digits = value.replace(/\D/g, '');
  if (digits.length === 12 && digits.startsWith('91')) {
    digits = digits.slice(2);
  }
  return digits.slice(0, 10);
}

function maskAadhaar(value: string) {
  const digits = value.replace(/\D/g, '');
  if (digits.length < 4) return 'XXXX-XXXX-XXXX';
  return `XXXX-XXXX-${digits.slice(-4)}`;
}

function buildRoomPricing(form: AddPgFormState): RoomPriceEntry[] {
  const mapping: Array<{ roomType: RoomTypeValue; raw: string }> = [
    { roomType: 'SINGLE', raw: form.singleRent },
    { roomType: 'DOUBLE', raw: form.doubleRent },
    { roomType: 'TRIPLE', raw: form.tripleRent },
    { roomType: 'FOUR_SHARING', raw: form.fourSharingRent },
  ];
  return mapping
    .filter((item) => item.raw.trim() !== '' && Number(item.raw) > 0)
    .map((item) => ({ roomType: item.roomType, rent: Number(item.raw) }));
}

export default function AddPgPage() {
  const router = useRouter();
  const { data: session, isLoading: isSessionLoading } = useSessionQuery(undefined, {
    refetchOnFocus: true,
    refetchOnReconnect: true,
  });

  const [form, setForm] = useState<AddPgFormState>(INITIAL_FORM);
  const [currentStep, setCurrentStep] = useState<number>(1);
  const [selectedFiles, setSelectedFiles] = useState<File[]>([]);
  const [previews, setPreviews] = useState<string[]>([]);
  const [loading, setLoading] = useState(false);
  const [errorMessage, setErrorMessage] = useState('');
  const [infoMessage, setInfoMessage] = useState('');

  const verificationStatus = session?.profile?.verificationStatus ?? 'NOT_VERIFIED';

  // Pre-fill mobile from session profile if empty
  useEffect(() => {
    const profilePhone = session?.profile?.phone;
    if (profilePhone && /^[6-9]\d{9}$/.test(profilePhone)) {
      setForm((prev) => ({
        ...prev,
        contactPhone: prev.contactPhone || profilePhone,
        confirmContactPhone: prev.confirmContactPhone || profilePhone,
      }));
    }
  }, [session?.profile?.phone]);

  const handleInputChange = (
    e: ChangeEvent<HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement>
  ) => {
    const { name, value } = e.target;
    setErrorMessage('');
    if (name === 'contactPhone' || name === 'confirmContactPhone') {
      setForm((prev) => ({ ...prev, [name]: cleanPhone(value) }));
      return;
    }
    if (name === 'aadhaarNumber') {
      const digits = value.replace(/\D/g, '').slice(0, 12);
      setForm((prev) => ({ ...prev, aadhaarNumber: digits }));
      return;
    }
    if (name === 'pincode') {
      setForm((prev) => ({ ...prev, pincode: value.replace(/\D/g, '').slice(0, 6) }));
      return;
    }
    setForm((prev) => ({ ...prev, [name]: value }));
  };

  const toggleAmenity = (key: AmenityKey) => {
    setForm((prev) => ({ ...prev, [key]: !prev[key] }));
  };

  const handleFileChange = (e: ChangeEvent<HTMLInputElement>) => {
    if (!e.target.files) return;
    setErrorMessage('');
    const incoming = Array.from(e.target.files);
    if (selectedFiles.length + incoming.length > CONFIG.MAX_IMAGE_COUNT) {
      setErrorMessage(`You can upload a maximum of ${CONFIG.MAX_IMAGE_COUNT} images.`);
      return;
    }
    setSelectedFiles((prev) => [...prev, ...incoming]);
    const nextPreviews = incoming.map((file) => URL.createObjectURL(file));
    setPreviews((prev) => [...prev, ...nextPreviews]);
    e.target.value = '';
  };

  const removeImage = (index: number) => {
    setSelectedFiles((prev) => prev.filter((_, i) => i !== index));
    setPreviews((prev) => {
      const target = prev[index];
      if (target) URL.revokeObjectURL(target);
      return prev.filter((_, i) => i !== index);
    });
  };

  const validateStep1 = (): string | null => {
    if (!form.pgName.trim() || form.pgName.trim().length < 2) {
      return 'Please enter a valid PG / Property name.';
    }
    if (!/^[6-9]\d{9}$/.test(form.contactPhone)) {
      return 'Please enter a valid 10-digit Indian Contact Number.';
    }
    if (form.contactPhone !== form.confirmContactPhone) {
      return 'Contact Number and Confirm Mobile Number must match.';
    }
    if (verificationStatus !== 'VERIFIED' || form.aadhaarNumber.trim() !== '') {
      if (!/^\d{12}$/.test(form.aadhaarNumber)) {
        return 'Please enter a valid 12-digit Aadhaar Number.';
      }
    }
    if (!form.address.trim()) {
      return 'Please enter the full property address.';
    }
    if (!form.landmark.trim()) {
      return 'Please enter a nearby landmark in Bhopal.';
    }
    if (!/^\d{6}$/.test(form.pincode)) {
      return 'Please enter a valid 6-digit pincode.';
    }
    if (buildRoomPricing(form).length === 0) {
      return 'Please enter genuine monthly rent for at least one room type.';
    }
    if (Number(form.securityDeposit) < 0 || Number.isNaN(Number(form.securityDeposit))) {
      return 'Security deposit must be 0 or greater.';
    }
    return null;
  };

  const goToStep = (targetStep: number) => {
    setErrorMessage('');
    setInfoMessage('');
    setCurrentStep(Math.min(Math.max(targetStep, 1), 4));
  };

  const nextStep = () => {
    setErrorMessage('');
    setInfoMessage('');
    if (currentStep === 1) {
      const err = validateStep1();
      if (err) {
        setErrorMessage(err);
        return;
      }
    }
    if (currentStep === 3 && selectedFiles.length < CONFIG.MIN_IMAGE_COUNT) {
      setErrorMessage(`Please upload at least ${CONFIG.MIN_IMAGE_COUNT} property images to proceed.`);
      return;
    }
    setCurrentStep((prev) => Math.min(prev + 1, 4));
  };

  const prevStep = () => {
    setErrorMessage('');
    setInfoMessage('');
    setCurrentStep((prev) => Math.max(prev - 1, 1));
  };

  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    if (currentStep !== 4) {
      return;
    }
    setErrorMessage('');
    setInfoMessage('');

    const step1Err = validateStep1();
    if (step1Err) {
      setErrorMessage(step1Err);
      setCurrentStep(1);
      return;
    }
    if (selectedFiles.length < CONFIG.MIN_IMAGE_COUNT) {
      setErrorMessage(`A minimum of ${CONFIG.MIN_IMAGE_COUNT} images is required before submitting.`);
      setCurrentStep(3);
      return;
    }

    setLoading(true);
    let uploadedImages: ImageObject[] = [];
    try {
      uploadedImages = await Promise.all(
        selectedFiles.map(async (file) => {
          const res = await uploadImageToCloudinary(file);
          return { publicId: res.publicId, url: res.url };
        })
      );

      const roomPricing = buildRoomPricing(form);
      const lowestRent = Math.min(...roomPricing.map((entry) => entry.rent));

      const payload = {
        pgName: form.pgName.trim(),
        propertyType: form.propertyType,
        category: form.category,
        gender: form.gender,
        roomType: roomPricing[0].roomType,
        roomPricing,
        rent: lowestRent,
        securityDeposit: Number(form.securityDeposit || 0),
        noticePeriod: form.noticePeriod,
        description: form.description.trim(),
        address: form.address.trim(),
        landmark: form.landmark.trim(),
        city: form.city.trim() || 'Bhopal',
        state: form.state.trim() || 'Madhya Pradesh',
        pincode: form.pincode.trim(),
        foodAvailable: form.foodAvailable,
        wifiAvailable: form.wifiAvailable,
        parkingAvailable: form.parkingAvailable,
        laundryAvailable: form.laundryAvailable,
        acAvailable: form.acAvailable,
        powerBackup: form.powerBackup,
        images: uploadedImages,
        contactPhone: form.contactPhone,
        confirmContactPhone: form.confirmContactPhone,
        ...(form.aadhaarNumber ? { aadhaarNumber: form.aadhaarNumber } : {}),
      };

      const response = await fetch(BACKEND_ENDPOINTS.PGS.OWNER_LISTINGS, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        credentials: 'include',
        body: JSON.stringify(payload),
      });

      const data = await response.json().catch(() => ({}));
      if (!response.ok) {
        throw new Error(data?.message || 'Failed to submit property listing.');
      }

      router.push(ROUTES.OWNER.ADD_PG_CONFIRMATION);
    } catch (error: unknown) {
      if (uploadedImages.length > 0) {
        try {
          await Promise.allSettled(
            uploadedImages.map((img) =>
              fetch(`/api/owner/pgs/images/unassigned?publicId=${encodeURIComponent(img.publicId)}`, {
                method: 'DELETE',
                credentials: 'include',
              })
            )
          );
        } catch {
          // Non-blocking cleanup failure
        }
      }
      setErrorMessage(
        error instanceof Error ? error.message : 'Could not create listing. Please try again.'
      );
    } finally {
      setLoading(false);
    }
  };

  if (isSessionLoading) {
    return (
      <div className="flex min-h-screen items-center justify-center bg-slate-50 text-sm font-semibold text-slate-500">
        Loading owner session...
      </div>
    );
  }

  const roomPricingSummary = buildRoomPricing(form);
  const selectedAmenities = AMENITY_OPTIONS.filter((option) => form[option.key]);

  return (
    <div className="min-h-screen bg-white pb-20 pt-4 sm:py-8 antialiased">
      <div className="mx-auto max-w-5xl px-2 sm:px-4">
        {verificationStatus !== 'VERIFIED' && (
          <div className="mb-5 flex flex-col gap-3 rounded-2xl border border-amber-200 bg-amber-50 p-4 sm:flex-row sm:items-center sm:justify-between">
            <div className="flex items-start gap-3">
              <ShieldCheck className="mt-0.5 h-5 w-5 shrink-0 text-amber-700" />
              <div>
                <p className="text-xs font-black text-amber-950">
                  Submit your property now — Status will be Pending Verification
                </p>
                <p className="mt-0.5 text-[11px] font-medium text-amber-800">
                  Your Aadhaar number is stored securely masked. The listing becomes publicly visible once our team approves both your owner verification and the listing.
                </p>
              </div>
            </div>
            <Link
              href="/owner/settings"
              className="shrink-0 rounded-xl bg-amber-700 px-4 py-2 text-center text-[11px] font-bold text-white transition hover:bg-amber-800"
            >
              Upload KYC Doc
            </Link>
          </div>
        )}

        {/* Soft Mint Header */}
        <div
          className="mb-5 rounded-2xl border border-emerald-100 p-5 sm:p-6 shadow-xs"
          style={{ background: 'linear-gradient(180deg, #F0FDF4 0%, #FFFFFF 100%)' }}
        >
          <span className="inline-flex items-center gap-1.5 rounded-full border border-emerald-200/80 bg-[#ECFDF5] px-3 py-1 text-[11px] font-black uppercase tracking-widest text-[#047857]">
            Bhopal • Zero Brokerage
          </span>
          <h1 className="mt-2.5 text-2xl font-black tracking-tight text-[#0F172A] sm:text-3xl">
            Add Your Property
          </h1>
          <p className="mt-1 text-xs font-bold text-[#059669] sm:text-sm">
            List your PG in 4 simple steps
          </p>
        </div>

        {/* 4-Node Horizontal Stepper */}
        <div className="mb-6 rounded-2xl border border-[#E2E8F0] bg-white px-3 py-4 sm:px-6 shadow-xs">
          <div className="relative flex items-start justify-between">
            <div className="absolute left-6 right-6 top-4 h-0.5 bg-[#E2E8F0]" aria-hidden="true">
              <div
                className="h-full bg-[#059669] transition-all duration-300"
                style={{ width: `${((currentStep - 1) / (STEPS.length - 1)) * 100}%` }}
              />
            </div>
            {STEPS.map((step) => {
              const isActive = currentStep === step.id;
              const isCompleted = currentStep > step.id;
              return (
                <button
                  key={step.id}
                  type="button"
                  onClick={() => {
                    if (step.id < currentStep) goToStep(step.id);
                  }}
                  aria-current={isActive ? 'step' : undefined}
                  className={`relative z-10 flex flex-1 flex-col items-center text-center transition ${
                    isCompleted ? 'cursor-pointer' : 'cursor-default'
                  }`}
                >
                  <span
                    className={`flex h-8 w-8 items-center justify-center rounded-full border-2 text-xs font-black transition-all ${
                      isActive || isCompleted
                        ? 'border-[#059669] bg-[#059669] text-white shadow-sm ring-4 ring-[#ECFDF5]'
                        : 'border-[#E2E8F0] bg-white text-[#64748B]'
                    }`}
                  >
                    {isActive || isCompleted ? <Check className="h-4 w-4 stroke-[3px]" /> : step.id}
                  </span>
                  <span
                    className={`mt-2 text-[10px] sm:text-xs leading-tight ${
                      isActive
                        ? 'font-black text-[#047857]'
                        : isCompleted
                          ? 'font-bold text-[#0F172A]'
                          : 'font-semibold text-[#64748B]'
                    }`}
                  >
                    {step.label}
                  </span>
                </button>
              );
            })}
          </div>
        </div>

        <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
          {/* Main Form Card */}
          <form
            onSubmit={currentStep === 4 ? handleSubmit : (e) => e.preventDefault()}
            className="rounded-2xl border border-[#E2E8F0] bg-white shadow-xs lg:col-span-2"
          >
            <div className="p-5 sm:p-7">
            <div className="mb-5 border-b border-[#E2E8F0]/80 pb-4">
              <h2 className="text-lg font-black text-[#0F172A]">
                {STEPS[currentStep - 1].label}
              </h2>
              <p className="mt-0.5 text-xs font-medium text-[#64748B]">
                {STEPS[currentStep - 1].desc}
              </p>
            </div>

            {errorMessage && (
              <div className="mb-4 rounded-xl border border-rose-200 bg-[#FEF2F2] px-4 py-3 text-xs font-semibold text-rose-700" role="alert">
                {errorMessage}
              </div>
            )}

            {infoMessage && (
              <div className="mb-4 rounded-xl border border-emerald-200 bg-[#ECFDF5] px-4 py-3 text-xs font-semibold text-[#047857]" role="status">
                {infoMessage}
              </div>
            )}

            {/* STEP 1: BASIC & VERIFICATION DETAILS */}
            {currentStep === 1 && (
              <div className="space-y-4">
                {/* PG / Property Name */}
                <div>
                  <label htmlFor="pgName" className="text-xs font-black text-[#0F172A]">
                    PG / Property Name <span className="text-rose-500">*</span>
                  </label>
                  <div className="relative mt-1.5">
                    <Building2 className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-[#64748B]" />
                    <input
                      id="pgName"
                      type="text"
                      name="pgName"
                      value={form.pgName}
                      onChange={handleInputChange}
                      placeholder="e.g. Sunrise Boys PG"
                      className="w-full rounded-xl border border-[#E2E8F0] bg-white pl-10 pr-3.5 py-2.5 text-xs sm:text-sm font-semibold text-[#0F172A] placeholder:text-[#64748B] outline-none transition focus:border-[#059669] focus:ring-4 focus:ring-[#059669]/10"
                    />
                  </div>
                </div>

                {/* Contact & Confirm Mobile (+91 prefix) */}
                <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                  <div>
                    <label htmlFor="contactPhone" className="text-xs font-black text-[#0F172A]">
                      Contact Number <span className="text-rose-500">*</span>
                    </label>
                    <div className="mt-1.5 flex overflow-hidden rounded-xl border border-[#E2E8F0] bg-white transition focus-within:border-[#059669] focus-within:ring-4 focus-within:ring-[#059669]/10">
                      <span className="inline-flex items-center border-r border-[#E2E8F0] bg-[#F8FAFC] px-3 text-xs font-bold text-[#1E293B]">
                        +91
                      </span>
                      <input
                        id="contactPhone"
                        type="tel"
                        inputMode="numeric"
                        name="contactPhone"
                        value={form.contactPhone}
                        onChange={handleInputChange}
                        placeholder="Enter 10-digit mobile number"
                        className="w-full min-w-0 bg-transparent px-3 py-2.5 text-xs sm:text-sm font-semibold text-[#0F172A] placeholder:text-[#64748B] outline-none"
                      />
                    </div>
                  </div>
                  <div>
                    <label htmlFor="confirmContactPhone" className="text-xs font-black text-[#0F172A]">
                      Confirm Mobile Number <span className="text-rose-500">*</span>
                    </label>
                    <div className="mt-1.5 flex overflow-hidden rounded-xl border border-[#E2E8F0] bg-white transition focus-within:border-[#059669] focus-within:ring-4 focus-within:ring-[#059669]/10">
                      <span className="inline-flex items-center border-r border-[#E2E8F0] bg-[#F8FAFC] px-3 text-xs font-bold text-[#1E293B]">
                        +91
                      </span>
                      <input
                        id="confirmContactPhone"
                        type="tel"
                        inputMode="numeric"
                        name="confirmContactPhone"
                        value={form.confirmContactPhone}
                        onChange={handleInputChange}
                        placeholder="Re-enter 10-digit mobile"
                        className="w-full min-w-0 bg-transparent px-3 py-2.5 text-xs sm:text-sm font-semibold text-[#0F172A] placeholder:text-[#64748B] outline-none"
                      />
                    </div>
                  </div>
                </div>

                {/* Aadhaar Number (shield icon) */}
                <div>
                  <label htmlFor="aadhaarNumber" className="text-xs font-black text-[#0F172A]">
                    Aadhaar Number (12-digit verification){' '}
                    {verificationStatus === 'VERIFIED' ? (
                      <span className="font-semibold text-[#047857]">(Already Verified)</span>
                    ) : (
                      <span className="text-rose-500">*</span>
                    )}
                  </label>
                  <div className="relative mt-1.5">
                    <ShieldCheck className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-[#059669]" />
                    <input
                      id="aadhaarNumber"
                      type="text"
                      inputMode="numeric"
                      maxLength={12}
                      name="aadhaarNumber"
                      value={form.aadhaarNumber}
                      onChange={handleInputChange}
                      placeholder="Enter 12-digit Aadhaar number"
                      className="w-full rounded-xl border border-[#E2E8F0] bg-white pl-10 pr-3.5 py-2.5 text-xs sm:text-sm font-semibold tracking-wider text-[#0F172A] placeholder:text-[#64748B] placeholder:tracking-normal outline-none transition focus:border-[#059669] focus:ring-4 focus:ring-[#059669]/10"
                    />
                  </div>
                  <p className="mt-1 text-[11px] font-medium text-[#64748B]">
                    Stored masked as <span className="font-bold text-[#1E293B]">XXXX-XXXX-1234</span> for admin verification only — never shown publicly.
                  </p>
                </div>

                {/* Property Type — 3 Pill Toggle Buttons */}
                <div>
                  <span className="block text-xs font-black text-[#0F172A]">
                    Property Type <span className="text-rose-500">*</span>
                  </span>
                  <div className="mt-1.5 grid grid-cols-3 gap-2.5" role="group" aria-label="Property Type">
                    {PROPERTY_TYPE_OPTIONS.map((option) => {
                      const Icon = option.icon;
                      const active = form.propertyType === option.value;
                      return (
                        <button
                          key={option.value}
                          type="button"
                          onClick={() => setForm((prev) => ({ ...prev, propertyType: option.value }))}
                          aria-pressed={active}
                          className={`inline-flex items-center justify-center gap-1.5 rounded-full border-2 px-3 py-2.5 text-xs sm:text-sm font-bold transition-all cursor-pointer ${
                            active
                              ? 'border-[#059669] bg-[#ECFDF5] text-[#047857] shadow-2xs'
                              : 'border-[#E2E8F0] bg-white text-[#64748B] hover:border-emerald-200 hover:text-[#0F172A]'
                          }`}
                        >
                          <Icon className={`h-4 w-4 shrink-0 ${active ? 'text-[#059669]' : 'text-[#64748B]'}`} />
                          <span>{option.label}</span>
                        </button>
                      );
                    })}
                  </div>
                </div>

                <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                  <div>
                    <label className="text-xs font-black text-[#0F172A]">Category</label>
                    <select
                      name="category"
                      value={form.category}
                      onChange={handleInputChange}
                      className="mt-1.5 w-full rounded-xl border border-[#E2E8F0] bg-white px-3.5 py-2.5 text-xs sm:text-sm font-semibold text-[#0F172A] outline-none focus:border-[#059669] focus:ring-4 focus:ring-[#059669]/10"
                    >
                      <option value="HOSTEL">Hostel</option>
                      <option value="BOYS">Boys PG</option>
                      <option value="GIRLS">Girls PG</option>
                      <option value="CO_LIVING">Co-Living</option>
                    </select>
                  </div>
                  <div>
                    <label className="text-xs font-black text-[#0F172A]">Gender Preference</label>
                    <select
                      name="gender"
                      value={form.gender}
                      onChange={handleInputChange}
                      className="mt-1.5 w-full rounded-xl border border-[#E2E8F0] bg-white px-3.5 py-2.5 text-xs sm:text-sm font-semibold text-[#0F172A] outline-none focus:border-[#059669] focus:ring-4 focus:ring-[#059669]/10"
                    >
                      <option value="MALE">Boys</option>
                      <option value="FEMALE">Girls</option>
                      <option value="UNISEX">Unisex / Co-Living</option>
                    </select>
                  </div>
                </div>

                {/* Bhopal Area / Complete Address */}
                <div className="space-y-3 rounded-2xl border border-[#E2E8F0] bg-[#F8FAFC] p-4">
                  <p className="text-xs font-black text-[#0F172A]">Bhopal Property Location</p>
                  <div>
                    <label htmlFor="address" className="text-[11px] font-bold text-[#1E293B]">
                      Bhopal Area / Complete Address <span className="text-rose-500">*</span>
                    </label>
                    <div className="relative mt-1">
                      <MapPin className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-[#059669]" />
                      <input
                        id="address"
                        type="text"
                        name="address"
                        value={form.address}
                        onChange={handleInputChange}
                        placeholder="House / Street / Locality (e.g. Zone 2, MP Nagar)"
                        className="w-full rounded-xl border border-[#E2E8F0] bg-white pl-10 pr-3.5 py-2.5 text-xs sm:text-sm font-semibold text-[#0F172A] placeholder:text-[#64748B] outline-none focus:border-[#059669] focus:ring-4 focus:ring-[#059669]/10"
                      />
                    </div>
                  </div>
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                    <div>
                      <label className="text-[11px] font-bold text-slate-700">
                        Nearby Landmark <span className="text-rose-500">*</span>
                      </label>
                      <input
                        type="text"
                        name="landmark"
                        value={form.landmark}
                        onChange={handleInputChange}
                        placeholder="e.g. Near DB City Mall"
                        className="mt-1 w-full rounded-xl border border-slate-200 bg-white px-3.5 py-2.5 text-xs font-semibold outline-none focus:border-emerald-600"
                      />
                    </div>
                    <div>
                      <label className="text-[11px] font-bold text-slate-700">
                        Pincode <span className="text-rose-500">*</span>
                      </label>
                      <input
                        type="text"
                        inputMode="numeric"
                        maxLength={6}
                        name="pincode"
                        value={form.pincode}
                        onChange={handleInputChange}
                        placeholder="462011"
                        className="mt-1 w-full rounded-xl border border-slate-200 bg-white px-3.5 py-2.5 text-xs font-semibold outline-none focus:border-emerald-600"
                      />
                    </div>
                  </div>
                  <div className="grid grid-cols-2 gap-3">
                    <div>
                      <label className="text-[11px] font-bold text-slate-700">City</label>
                      <input
                        type="text"
                        name="city"
                        value={form.city}
                        onChange={handleInputChange}
                        className="mt-1 w-full rounded-xl border border-slate-200 bg-white px-3.5 py-2.5 text-xs font-semibold outline-none focus:border-emerald-600"
                      />
                    </div>
                    <div>
                      <label className="text-[11px] font-bold text-slate-700">State</label>
                      <input
                        type="text"
                        name="state"
                        value={form.state}
                        onChange={handleInputChange}
                        className="mt-1 w-full rounded-xl border border-slate-200 bg-white px-3.5 py-2.5 text-xs font-semibold outline-none focus:border-emerald-600"
                      />
                    </div>
                  </div>
                </div>

                {/* Real Per-Room Pricing */}
                <div className="space-y-3 rounded-2xl border border-emerald-100 bg-emerald-50/40 p-4">
                  <div>
                    <p className="text-xs font-black text-slate-900">
                      Room Pricing (Actual Monthly Rent) <span className="text-rose-500">*</span>
                    </p>
                    <p className="text-[11px] font-medium text-slate-600">
                      Enter genuine rent for each available room type (at least one required).
                    </p>
                  </div>
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                    {ROOM_TYPES.map((room) => {
                      const fieldName =
                        room.value === 'SINGLE'
                          ? 'singleRent'
                          : room.value === 'DOUBLE'
                            ? 'doubleRent'
                            : room.value === 'TRIPLE'
                              ? 'tripleRent'
                              : 'fourSharingRent';
                      return (
                        <div key={room.value}>
                          <label className="text-[11px] font-bold text-slate-700">
                            {room.label}
                          </label>
                          <input
                            type="number"
                            min="1"
                            name={fieldName}
                            value={form[fieldName]}
                            onChange={handleInputChange}
                            placeholder={room.placeholder}
                            className="mt-1 w-full rounded-xl border border-slate-200 bg-white px-3.5 py-2.5 text-xs font-semibold outline-none focus:border-emerald-600"
                          />
                        </div>
                      );
                    })}
                  </div>
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                    <div>
                      <label className="text-[11px] font-bold text-slate-700">
                        Security Deposit (₹)
                      </label>
                      <input
                        type="number"
                        min="0"
                        name="securityDeposit"
                        value={form.securityDeposit}
                        onChange={handleInputChange}
                        className="mt-1 w-full rounded-xl border border-slate-200 bg-white px-3.5 py-2.5 text-xs font-semibold outline-none focus:border-emerald-600"
                      />
                    </div>
                    <div>
                      <label className="text-[11px] font-bold text-slate-700">Notice Period</label>
                      <select
                        name="noticePeriod"
                        value={form.noticePeriod}
                        onChange={handleInputChange}
                        className="mt-1 w-full rounded-xl border border-slate-200 bg-white px-3.5 py-2.5 text-xs font-semibold outline-none focus:border-emerald-600"
                      >
                        <option value="None">No Notice Period</option>
                        <option value="1 Month">1 Month</option>
                        <option value="2 Months">2 Months</option>
                      </select>
                    </div>
                  </div>
                </div>

                <div>
                  <label className="text-xs font-black text-slate-800">
                    Description <span className="font-normal text-slate-400">(optional)</span>
                  </label>
                  <textarea
                    name="description"
                    rows={3}
                    maxLength={1000}
                    value={form.description}
                    onChange={handleInputChange}
                    placeholder="Highlight timings, meal menu, distance to colleges, and house rules..."
                    className="mt-1.5 w-full rounded-xl border border-slate-200 bg-slate-50/50 px-3.5 py-2.5 text-xs font-semibold outline-none focus:border-emerald-600 focus:bg-white"
                  />
                </div>
              </div>
            )}

            {/* STEP 2: AMENITIES */}
            {currentStep === 2 && (
              <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
                {AMENITY_OPTIONS.map((amenity) => {
                  const Icon = amenity.icon;
                  const checked = form[amenity.key];
                  return (
                    <button
                      key={amenity.key}
                      type="button"
                      onClick={() => toggleAmenity(amenity.key)}
                      aria-pressed={checked}
                      className={`flex flex-col items-center justify-center gap-2 rounded-2xl border p-4 text-center transition cursor-pointer ${
                        checked
                          ? 'border-[#059669] bg-emerald-50 text-emerald-900 ring-1 ring-emerald-200'
                          : 'border-slate-200 bg-slate-50/60 text-slate-600 hover:bg-white'
                      }`}
                    >
                      <Icon className={`h-6 w-6 ${checked ? 'text-[#059669]' : 'text-slate-400'}`} />
                      <span className="text-xs font-bold">{amenity.label}</span>
                      <span className={`text-[10px] font-bold uppercase ${checked ? 'text-emerald-700' : 'text-slate-400'}`}>
                        {checked ? 'Included' : 'Tap to add'}
                      </span>
                    </button>
                  );
                })}
              </div>
            )}

            {/* STEP 3: IMAGES (MIN 3) */}
            {currentStep === 3 && (
              <div className="space-y-4">
                <div className="relative flex cursor-pointer flex-col items-center justify-center rounded-2xl border-2 border-dashed border-slate-200 bg-slate-50/40 p-7 text-center transition hover:bg-slate-50">
                  <input
                    type="file"
                    multiple
                    accept="image/*"
                    onChange={handleFileChange}
                    className="absolute inset-0 cursor-pointer opacity-0"
                  />
                  <Upload className="mb-2 h-8 w-8 text-[#059669]" />
                  <p className="text-xs font-bold text-slate-800">
                    Click or drag property photos here
                  </p>
                  <p className="mt-1 text-[11px] font-semibold text-slate-500">
                    Mandatory: Upload at least {CONFIG.MIN_IMAGE_COUNT} images (max {CONFIG.MAX_IMAGE_COUNT}).
                  </p>
                </div>

                {previews.length > 0 && (
                  <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
                    {previews.map((src, index) => (
                      <div
                        key={src}
                        className="relative aspect-square overflow-hidden rounded-xl border border-slate-200 shadow-xs"
                      >
                        <Image
                          src={src}
                          alt={`Property photo ${index + 1}`}
                          fill
                          className="object-cover"
                        />
                        <button
                          type="button"
                          onClick={() => removeImage(index)}
                          aria-label={`Remove image ${index + 1}`}
                          className="absolute right-1.5 top-1.5 rounded-lg bg-rose-600 p-1.5 text-white hover:bg-rose-700 cursor-pointer"
                        >
                          <Trash2 className="h-3.5 w-3.5" />
                        </button>
                        <span className="absolute bottom-1.5 left-1.5 rounded bg-slate-950/75 px-1.5 py-0.5 text-[9px] font-bold uppercase text-white">
                          Img {index + 1}
                        </span>
                      </div>
                    ))}
                  </div>
                )}

                <div className="flex items-center gap-2 rounded-xl bg-slate-50 p-3">
                  <span
                    className={`flex h-5 w-5 items-center justify-center rounded-full text-[11px] font-black text-white ${
                      previews.length >= CONFIG.MIN_IMAGE_COUNT ? 'bg-[#059669]' : 'bg-amber-500'
                    }`}
                  >
                    {previews.length >= CONFIG.MIN_IMAGE_COUNT ? '✓' : '!'}
                  </span>
                  <p className="text-xs font-bold text-slate-700">
                    Selected: {previews.length} / {CONFIG.MIN_IMAGE_COUNT} minimum images
                    {previews.length < CONFIG.MIN_IMAGE_COUNT &&
                      ` (Add ${CONFIG.MIN_IMAGE_COUNT - previews.length} more)`}
                  </p>
                </div>
              </div>
            )}

            {/* STEP 4: RECHECK / REVIEW SCREEN */}
            {currentStep === 4 && (
              <div className="space-y-4">
                <div className="flex items-start gap-3 rounded-2xl border border-emerald-200 bg-emerald-50/60 p-4">
                  <CheckCircle2 className="mt-0.5 h-5 w-5 shrink-0 text-[#059669]" />
                  <div>
                    <p className="text-xs font-black text-emerald-950">
                      Recheck all details before submitting
                    </p>
                    <p className="mt-0.5 text-[11px] font-medium text-emerald-800">
                      Use the Edit buttons below to update any section without losing your entered data.
                    </p>
                  </div>
                </div>

                {/* Review Section 1 */}
                <div className="rounded-2xl border border-slate-200 p-4 space-y-2">
                  <div className="flex items-center justify-between">
                    <h3 className="text-xs font-black uppercase tracking-wider text-slate-900">
                      1. Basic &amp; Verification Details
                    </h3>
                    <button
                      type="button"
                      onClick={() => goToStep(1)}
                      className="inline-flex items-center gap-1 rounded-lg bg-slate-100 px-2.5 py-1 text-[11px] font-bold text-slate-700 hover:bg-slate-200 cursor-pointer"
                    >
                      <Pencil className="h-3 w-3" />
                      <span>Edit</span>
                    </button>
                  </div>
                  <div className="grid grid-cols-1 gap-1.5 text-xs text-slate-600 sm:grid-cols-2">
                    <p><strong className="text-slate-900">PG Name:</strong> {form.pgName}</p>
                    <p><strong className="text-slate-900">Type:</strong> {form.propertyType} ({form.category})</p>
                    <p><strong className="text-slate-900">Contact:</strong> {form.contactPhone}</p>
                    <p>
                      <strong className="text-slate-900">Aadhaar:</strong>{' '}
                      {form.aadhaarNumber ? maskAadhaar(form.aadhaarNumber) : 'Verified on file'}
                    </p>
                    <p className="sm:col-span-2">
                      <strong className="text-slate-900">Address:</strong> {form.address}, {form.landmark}, {form.city}, {form.state} - {form.pincode}
                    </p>
                    <p className="sm:col-span-2">
                      <strong className="text-slate-900">Room Pricing:</strong>{' '}
                      {roomPricingSummary
                        .map((entry) => `${entry.roomType.replace('_', ' ')}: ₹${entry.rent.toLocaleString('en-IN')}/mo`)
                        .join(' • ')}
                    </p>
                    <p><strong className="text-slate-900">Deposit:</strong> ₹{Number(form.securityDeposit || 0).toLocaleString('en-IN')}</p>
                    <p><strong className="text-slate-900">Notice Period:</strong> {form.noticePeriod}</p>
                  </div>
                </div>

                {/* Review Section 2 */}
                <div className="rounded-2xl border border-slate-200 p-4 space-y-2">
                  <div className="flex items-center justify-between">
                    <h3 className="text-xs font-black uppercase tracking-wider text-slate-900">
                      2. Amenities
                    </h3>
                    <button
                      type="button"
                      onClick={() => goToStep(2)}
                      className="inline-flex items-center gap-1 rounded-lg bg-slate-100 px-2.5 py-1 text-[11px] font-bold text-slate-700 hover:bg-slate-200 cursor-pointer"
                    >
                      <Pencil className="h-3 w-3" />
                      <span>Edit</span>
                    </button>
                  </div>
                  {selectedAmenities.length === 0 ? (
                    <p className="text-xs font-medium text-slate-500">No amenities selected.</p>
                  ) : (
                    <div className="flex flex-wrap gap-1.5">
                      {selectedAmenities.map((item) => (
                        <span
                          key={item.key}
                          className="rounded-lg border border-emerald-200 bg-emerald-50 px-2.5 py-1 text-[11px] font-bold text-emerald-800"
                        >
                          {item.label}
                        </span>
                      ))}
                    </div>
                  )}
                </div>

                {/* Review Section 3 */}
                <div className="rounded-2xl border border-slate-200 p-4 space-y-2">
                  <div className="flex items-center justify-between">
                    <h3 className="text-xs font-black uppercase tracking-wider text-slate-900">
                      3. Property Images ({previews.length})
                    </h3>
                    <button
                      type="button"
                      onClick={() => goToStep(3)}
                      className="inline-flex items-center gap-1 rounded-lg bg-slate-100 px-2.5 py-1 text-[11px] font-bold text-slate-700 hover:bg-slate-200 cursor-pointer"
                    >
                      <Pencil className="h-3 w-3" />
                      <span>Edit</span>
                    </button>
                  </div>
                  <div className="grid grid-cols-3 gap-2 sm:grid-cols-4">
                    {previews.map((src, index) => (
                      <div key={src} className="relative aspect-square overflow-hidden rounded-lg border border-slate-200">
                        <Image src={src} alt={`Review photo ${index + 1}`} fill className="object-cover" />
                      </div>
                    ))}
                  </div>
                </div>
              </div>
            )}

            </div>

            {/* Sticky Bottom Action Bar */}
            <div className="sticky bottom-16 md:bottom-0 z-30 flex flex-col-reverse gap-3 rounded-b-2xl border-t border-[#E2E8F0] bg-white/95 px-5 py-4 backdrop-blur-md sm:flex-row sm:items-center sm:justify-between sm:px-7">
              {currentStep > 1 ? (
                <button
                  type="button"
                  onClick={prevStep}
                  disabled={loading}
                  className="inline-flex items-center justify-center gap-1.5 rounded-full border border-[#E2E8F0] bg-white px-5 py-2.5 text-xs font-bold text-[#1E293B] hover:border-emerald-200 hover:bg-[#F0FDF4] cursor-pointer disabled:opacity-50"
                >
                  <ArrowLeft className="h-4 w-4" />
                  <span>Back</span>
                </button>
              ) : (
                <Link
                  href={ROUTES.OWNER.DASHBOARD}
                  className="inline-flex items-center justify-center gap-1.5 rounded-full border border-[#E2E8F0] bg-white px-5 py-2.5 text-xs font-bold text-[#1E293B] hover:border-emerald-200 hover:bg-[#F0FDF4]"
                >
                  <ArrowLeft className="h-4 w-4" />
                  <span>Back</span>
                </Link>
              )}

              {currentStep < 4 ? (
                <button
                  key="wizard-next"
                  type="button"
                  onClick={nextStep}
                  className="inline-flex items-center justify-center gap-1.5 rounded-full bg-[#047857] px-7 py-2.5 text-xs sm:text-sm font-bold text-white shadow-xs transition hover:bg-[#059669] cursor-pointer"
                >
                  <span>Next Step</span>
                  <ArrowRight className="h-4 w-4" />
                </button>
              ) : (
                <button
                  key="wizard-submit"
                  type="submit"
                  disabled={loading}
                  className="inline-flex items-center justify-center gap-2 rounded-full bg-[#047857] px-8 py-2.5 text-xs sm:text-sm font-bold text-white shadow-sm transition hover:bg-[#059669] cursor-pointer disabled:opacity-60"
                >
                  {loading ? 'Uploading & Submitting...' : 'Submit'}
                </button>
              )}
            </div>
          </form>

          {/* Sidebar */}
          <aside className="space-y-4">
            <div className="rounded-3xl border border-slate-200/80 bg-white p-5 shadow-xs">
              <h3 className="text-sm font-black text-slate-900">What happens next?</h3>
              <ul className="mt-3 space-y-2.5 text-xs font-medium text-slate-600">
                <li>1. You review and submit your listing details.</li>
                <li>2. Our team verifies your listing and owner details within 24 hours.</li>
                <li>3. Once approved, it moves to your <strong>Approved</strong> tab and goes live for Bhopal students.</li>
              </ul>
            </div>

            <div className="rounded-3xl border border-slate-200/80 bg-white p-5 shadow-xs">
              <h3 className="text-sm font-black text-slate-900">Need Help?</h3>
              <p className="mt-1 text-[11px] font-medium text-slate-500">
                Contact our local Bhopal team if you face any issue while submitting your property.
              </p>
              <Link
                href={ROUTES.SUPPORT}
                className="mt-3 inline-flex w-full items-center justify-center gap-1.5 rounded-xl border border-emerald-600 px-4 py-2 text-xs font-bold text-emerald-700 hover:bg-emerald-600 hover:text-white transition"
              >
                <HelpCircle className="h-4 w-4" />
                <span>Contact Support</span>
              </Link>
            </div>
          </aside>
        </div>
      </div>
    </div>
  );
}
