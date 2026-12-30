'use client';

import { useEffect, useState, FormEvent } from 'react';
import type { PG, PropertyType } from '@/types/pg.types';
import { BACKEND_ENDPOINTS } from '@/api/endpoints';
import { appendExpectedVersion, toJsonExpectedVersion } from '@/lib/pgVersion';
import { PGDetailsModal } from './PGDetailsModal';

const MAX_FEATURED = 6;

interface AdminPGListProps {
  initialItems?: PG[];
  totalFeaturedCount?: number;
  onActionCompleted?: () => void | Promise<void>;
  status?: 'ALL' | 'PENDING' | 'APPROVED' | 'REJECTED';
}

type ActionState = {
  id: string | null;
  type: 'approve' | 'reject' | 'delete' | 'publish' | 'featured' | 'save' | null;
};

interface EditFormState {
  pgName: string;
  propertyType: PropertyType;
  category: 'BOYS' | 'GIRLS' | 'CO_LIVING' | 'HOSTEL';
  gender: 'MALE' | 'FEMALE' | 'UNISEX';
  roomType: 'SINGLE' | 'DOUBLE' | 'TRIPLE' | 'FOUR_SHARING';
  rent: string;
  securityDeposit: string;
  noticePeriod: string;
  address: string;
  landmark: string;
  city: string;
  state: string;
  pincode: string;
  description: string;
  foodAvailable: boolean;
  wifiAvailable: boolean;
  parkingAvailable: boolean;
  laundryAvailable: boolean;
  acAvailable: boolean;
  powerBackup: boolean;
}

const EMPTY_FORM: EditFormState = {
  pgName: '',
  propertyType: 'PG',
  category: 'HOSTEL',
  gender: 'MALE',
  roomType: 'SINGLE',
  rent: '',
  securityDeposit: '0',
  noticePeriod: '1 Month',
  address: '',
  landmark: '',
  city: 'Bhopal',
  state: 'Madhya Pradesh',
  pincode: '462001',
  description: '',
  foodAvailable: false,
  wifiAvailable: false,
  parkingAvailable: false,
  laundryAvailable: false,
  acAvailable: false,
  powerBackup: false,
};

function formFromPG(pg: PG): EditFormState {
  return {
    pgName: pg.pgName || '',
    propertyType: pg.propertyType || 'PG',
    category: (pg.category as EditFormState['category']) || 'HOSTEL',
    gender: pg.gender || 'MALE',
    roomType: (pg.roomType as EditFormState['roomType']) || 'SINGLE',
    rent: pg.rent !== undefined && pg.rent !== null ? String(pg.rent) : '',
    securityDeposit: pg.securityDeposit !== undefined && pg.securityDeposit !== null ? String(pg.securityDeposit) : '0',
    noticePeriod: pg.noticePeriod || '1 Month',
    address: pg.address || '',
    landmark: pg.landmark || '',
    city: pg.city || 'Bhopal',
    state: pg.state || 'Madhya Pradesh',
    pincode: pg.pincode || '462001',
    description: pg.description || '',
    foodAvailable: Boolean(pg.foodAvailable),
    wifiAvailable: Boolean(pg.wifiAvailable),
    parkingAvailable: Boolean(pg.parkingAvailable),
    laundryAvailable: Boolean(pg.laundryAvailable),
    acAvailable: Boolean(pg.acAvailable),
    powerBackup: Boolean(pg.powerBackup),
  };
}

async function readErrorMessage(response: Response, fallback: string): Promise<string> {
  const text = await response.text().catch(() => '');
  if (!text) return fallback;
  try {
    const parsed = JSON.parse(text) as { message?: string };
    return parsed?.message || text;
  } catch {
    return text;
  }
}

export function AdminPGList({
  initialItems = [],
  totalFeaturedCount,
  onActionCompleted,
  status = 'PENDING',
}: AdminPGListProps) {
  const [items, setItems] = useState<PG[]>(initialItems);
  const [selectedPG, setSelectedPG] = useState<PG | null>(null);
  const [actionState, setActionState] = useState<ActionState>({ id: null, type: null });
  const [error, setError] = useState<string | null>(null);
  const [successMsg, setSuccessMsg] = useState<string | null>(null);
  const [rejectingTarget, setRejectingTarget] = useState<{ id: string; version: number | null | undefined } | null>(null);
  const [rejectReason, setRejectReason] = useState('');

  // Create / Edit modal state
  const [editorMode, setEditorMode] = useState<'create' | 'edit' | null>(null);
  const [editingPg, setEditingPg] = useState<PG | null>(null);
  const [form, setForm] = useState<EditFormState>(EMPTY_FORM);
  const [editorError, setEditorError] = useState<string | null>(null);
  const [editorConflict, setEditorConflict] = useState(false);

  useEffect(() => {
    setItems(initialItems);
  }, [initialItems]);

  const featuredCount =
    typeof totalFeaturedCount === 'number'
      ? totalFeaturedCount
      : items.filter((item) => item.isFeatured).length;

  const notifySuccess = (msg: string) => {
    setError(null);
    setSuccessMsg(msg);
    setTimeout(() => setSuccessMsg(null), 4000);
  };

  const isEligibleForFeatured = (pg: PG) =>
    pg.approvalStatus === 'APPROVED' &&
    pg.published !== false &&
    pg.ownerVerificationStatus === 'VERIFIED';

  const approve = async (pg: PG) => {
    setError(null);
    setActionState({ id: pg.id, type: 'approve' });
    try {
      const response = await fetch(BACKEND_ENDPOINTS.ADMIN.APPROVE_PG(pg.id), {
        method: 'PUT',
        credentials: 'include',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ expectedVersion: toJsonExpectedVersion(pg.version) }),
      });
      if (!response.ok) {
        if (response.status === 409) {
          setSelectedPG(null);
          await onActionCompleted?.();
        }
        throw new Error(await readErrorMessage(response, 'Failed to approve PG listing.'));
      }
      setSelectedPG(null);
      notifySuccess('PG listing approved successfully.');
      await onActionCompleted?.();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to approve PG listing.');
    } finally {
      setActionState({ id: null, type: null });
    }
  };

  const openRejectDialog = (pg: PG) => {
    setRejectingTarget({ id: pg.id, version: pg.version });
    setRejectReason('');
    setError(null);
  };

  const reject = async () => {
    if (!rejectingTarget) return;
    const trimmedReason = rejectReason.trim();
    if (!trimmedReason) {
      setError('Rejection reason is mandatory and cannot be blank.');
      return;
    }

    setError(null);
    setActionState({ id: rejectingTarget.id, type: 'reject' });
    try {
      const response = await fetch(BACKEND_ENDPOINTS.ADMIN.REJECT_PG(rejectingTarget.id), {
        method: 'POST',
        credentials: 'include',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          reason: trimmedReason,
          expectedVersion: toJsonExpectedVersion(rejectingTarget.version),
        }),
      });
      if (!response.ok) {
        if (response.status === 409) {
          setRejectingTarget(null);
          setRejectReason('');
          setSelectedPG(null);
          await onActionCompleted?.();
        }
        throw new Error(await readErrorMessage(response, 'Failed to reject PG listing.'));
      }
      setRejectingTarget(null);
      setRejectReason('');
      setSelectedPG(null);
      notifySuccess('PG listing rejected with reason saved.');
      await onActionCompleted?.();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to reject PG listing.');
    } finally {
      setActionState({ id: null, type: null });
    }
  };

  const togglePublish = async (pg: PG) => {
    const nextPublished = pg.published === false;
    setError(null);
    setActionState({ id: pg.id, type: 'publish' });
    try {
      const response = await fetch(BACKEND_ENDPOINTS.ADMIN.PUBLISH_PG(pg.id), {
        method: 'PATCH',
        credentials: 'include',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          published: nextPublished,
          expectedVersion: toJsonExpectedVersion(pg.version),
        }),
      });
      if (!response.ok) {
        if (response.status === 409) {
          await onActionCompleted?.();
        }
        throw new Error(await readErrorMessage(response, 'Failed to update publish status.'));
      }
      notifySuccess(nextPublished ? 'Listing published.' : 'Listing unpublished from public site.');
      await onActionCompleted?.();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to update publish status.');
    } finally {
      setActionState({ id: null, type: null });
    }
  };

  const toggleFeatured = async (pg: PG) => {
    const nextFeatured = !pg.isFeatured;
    if (nextFeatured && !isEligibleForFeatured(pg)) {
      setError('Only approved, published listings owned by verified owners can be featured.');
      return;
    }
    if (nextFeatured && featuredCount >= MAX_FEATURED) {
      setError(`Maximum ${MAX_FEATURED} featured PGs allowed. Please unfeature one first.`);
      return;
    }
    setError(null);
    setActionState({ id: pg.id, type: 'featured' });
    try {
      const response = await fetch(BACKEND_ENDPOINTS.ADMIN.FEATURED_PG(pg.id), {
        method: 'PATCH',
        credentials: 'include',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          featured: nextFeatured,
          expectedVersion: toJsonExpectedVersion(pg.version),
        }),
      });
      if (!response.ok) {
        if (response.status === 409) {
          await onActionCompleted?.();
        }
        throw new Error(await readErrorMessage(response, 'Failed to update featured status.'));
      }
      notifySuccess(nextFeatured ? 'Listing marked as Featured.' : 'Listing removed from Featured.');
      await onActionCompleted?.();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to update featured status.');
    } finally {
      setActionState({ id: null, type: null });
    }
  };

  const deletePG = async (pg: PG) => {
    if (!window.confirm(`Permanently delete "${pg.pgName}" and its Cloudinary images?`)) {
      return;
    }
    setError(null);
    setActionState({ id: pg.id, type: 'delete' });
    try {
      const response = await fetch(
        appendExpectedVersion(BACKEND_ENDPOINTS.ADMIN.BY_ID(pg.id), pg.version),
        {
          method: 'DELETE',
          credentials: 'include',
        }
      );
      if (!response.ok) {
        if (response.status === 409) {
          setSelectedPG(null);
          await onActionCompleted?.();
        }
        throw new Error(await readErrorMessage(response, 'Failed to delete PG listing.'));
      }
      setSelectedPG(null);
      notifySuccess('PG listing deleted successfully.');
      await onActionCompleted?.();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to delete PG listing.');
    } finally {
      setActionState({ id: null, type: null });
    }
  };

  const openCreateModal = () => {
    setEditingPg(null);
    setForm(EMPTY_FORM);
    setEditorMode('create');
    setError(null);
    setEditorError(null);
    setEditorConflict(false);
  };

  const openEditModal = (pg: PG) => {
    setEditingPg(pg);
    setForm(formFromPG(pg));
    setEditorMode('edit');
    setError(null);
    setEditorError(null);
    setEditorConflict(false);
  };

  const reloadEditingListing = async () => {
    if (!editingPg) return;
    setActionState({ id: editingPg.id, type: 'save' });
    try {
      const response = await fetch(BACKEND_ENDPOINTS.ADMIN.BY_ID(editingPg.id), {
        credentials: 'include',
        cache: 'no-store',
      });
      if (!response.ok) {
        throw new Error(await readErrorMessage(response, 'Failed to reload the latest listing.'));
      }
      const latest = (await response.json()) as PG;
      setEditingPg(latest);
      setForm(formFromPG(latest));
      setEditorError(null);
      setEditorConflict(false);
      await onActionCompleted?.();
    } catch (err) {
      setEditorError(err instanceof Error ? err.message : 'Failed to reload the latest listing.');
    } finally {
      setActionState({ id: null, type: null });
    }
  };

  const handleSaveEditor = async (e: FormEvent) => {
    e.preventDefault();
    if (!form.pgName.trim() || !form.address.trim() || !form.landmark.trim() || Number(form.rent) <= 0) {
      setEditorError('PG Name, Address, Landmark, and a positive Monthly Rent are required.');
      return;
    }

    setActionState({ id: editingPg?.id ?? 'new', type: 'save' });
    setError(null);
    setEditorError(null);
    setEditorConflict(false);
    try {
      const isEdit = editorMode === 'edit' && editingPg;
      const payload = {
        ...form,
        ...(isEdit && typeof editingPg.version === 'number' ? { version: editingPg.version } : {}),
        rent: Number(form.rent),
        securityDeposit: Number(form.securityDeposit || 0),
        images: editingPg?.images ?? [],
        isFeatured: editingPg?.isFeatured ?? false,
        published: editingPg?.published ?? true,
      };
      const response = await fetch(
        isEdit
          ? appendExpectedVersion(BACKEND_ENDPOINTS.ADMIN.BY_ID(editingPg.id), editingPg.version)
          : BACKEND_ENDPOINTS.ADMIN.PGS,
        {
          method: isEdit ? 'PUT' : 'POST',
          credentials: 'include',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(payload),
        }
      );
      if (!response.ok) {
        const message = await readErrorMessage(response, 'Failed to save PG listing.');
        if (response.status === 409) {
          setEditorConflict(true);
          setEditorError(`${message} Please reload the latest listing before saving again.`);
          await onActionCompleted?.();
          return;
        }
        throw new Error(message);
      }
      setEditorMode(null);
      setEditingPg(null);
      setEditorError(null);
      setEditorConflict(false);
      notifySuccess(isEdit ? 'Listing updated successfully.' : 'Listing created successfully.');
      await onActionCompleted?.();
    } catch (err) {
      setEditorError(err instanceof Error ? err.message : 'Failed to save PG listing.');
    } finally {
      setActionState({ id: null, type: null });
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="inline-flex items-center gap-2 rounded-xl border border-amber-200 bg-amber-50 px-3 py-1.5 text-xs font-bold text-amber-900">
          <span>Featured Slots Used:</span>
          <span className="rounded-md bg-white px-2 py-0.5 text-amber-700">
            {featuredCount} / {MAX_FEATURED}
          </span>
        </div>

        <button
          type="button"
          onClick={openCreateModal}
          className="rounded-xl bg-[#059669] px-4 py-2 text-xs font-bold text-white hover:bg-[#047857] cursor-pointer"
        >
          + Create Listing
        </button>
      </div>

      {successMsg && (
        <div className="rounded-xl border border-emerald-200 bg-emerald-50 p-3.5 text-xs font-bold text-emerald-800">
          {successMsg}
        </div>
      )}

      {error && (
        <div className="rounded-xl border border-rose-200 bg-rose-50 p-3.5 text-xs font-bold text-rose-700">
          {error}
        </div>
      )}

      {items.length === 0 && (
        <div className="rounded-2xl border border-dashed border-slate-200 bg-slate-50/50 p-8 text-center text-xs font-semibold text-slate-500">
          No {status === 'ALL' ? '' : status.toLowerCase()} listings found.
        </div>
      )}

      {items.map((item) => {
        const isBusy = actionState.id === item.id;
        return (
          <div
            key={item.id}
            className="rounded-2xl border border-slate-200/80 bg-slate-50/50 p-5"
          >
            <div className="flex flex-col gap-4 lg:flex-row lg:items-center lg:justify-between">
              <div className="space-y-2 min-w-0 flex-1">
                <div className="flex flex-wrap items-center gap-2">
                  <h3 className="text-base font-black text-slate-900">{item.pgName}</h3>
                  <span
                    className={`rounded-full px-2.5 py-0.5 text-[11px] font-bold ${
                      item.approvalStatus === 'APPROVED'
                        ? 'bg-emerald-100 text-emerald-800'
                        : item.approvalStatus === 'REJECTED'
                          ? 'bg-rose-100 text-rose-800'
                          : 'bg-amber-100 text-amber-800'
                    }`}
                  >
                    {item.approvalStatus}
                  </span>
                  {item.approvalStatus === 'APPROVED' && (
                    <span
                      className={`rounded-full px-2.5 py-0.5 text-[11px] font-bold ${
                        item.published === false
                          ? 'bg-slate-200 text-slate-700'
                          : 'bg-blue-50 text-blue-700 border border-blue-200'
                      }`}
                    >
                      {item.published === false ? 'Unpublished' : 'Published'}
                    </span>
                  )}
                  {item.isFeatured && (
                    <span className="rounded-full bg-amber-100 px-2.5 py-0.5 text-[11px] font-bold text-amber-800">
                      ★ Featured
                    </span>
                  )}
                </div>

                <div className="grid gap-1.5 text-xs text-slate-600 sm:grid-cols-2 lg:grid-cols-4">
                  <p><strong className="text-slate-900">Type:</strong> {item.propertyType || 'PG'}</p>
                  <p><strong className="text-slate-900">Rent:</strong> ₹{item.rent}/mo</p>
                  <p><strong className="text-slate-900">City:</strong> {item.city}</p>
                  <p>
                    <strong className="text-slate-900">Aadhaar:</strong>{' '}
                    {item.ownerMaskedAadhaar || 'N/A'}
                  </p>
                </div>

                {item.approvalStatus === 'REJECTED' && item.rejectionReason && (
                  <p className="rounded-xl border border-rose-200 bg-rose-50 px-3 py-1.5 text-xs font-semibold text-rose-800">
                    <strong>Rejection Reason:</strong> {item.rejectionReason}
                  </p>
                )}
              </div>

              <div className="flex flex-wrap items-center gap-2 shrink-0">
                <button
                  type="button"
                  onClick={() => setSelectedPG(item)}
                  className="rounded-xl border border-slate-200 bg-white px-3 py-1.5 text-xs font-bold text-slate-700 hover:bg-slate-100 cursor-pointer"
                >
                  View Details
                </button>
                <button
                  type="button"
                  onClick={() => openEditModal(item)}
                  className="rounded-xl border border-emerald-200 bg-emerald-50 px-3 py-1.5 text-xs font-bold text-emerald-700 hover:bg-emerald-100 cursor-pointer"
                >
                  Edit
                </button>
                {item.approvalStatus === 'PENDING' && (
                  <>
                    <button
                      type="button"
                      disabled={isBusy}
                      onClick={() => approve(item)}
                      className="rounded-xl bg-[#059669] px-3 py-1.5 text-xs font-bold text-white hover:bg-[#047857] disabled:opacity-50 cursor-pointer"
                    >
                      Approve
                    </button>
                    <button
                      type="button"
                      disabled={isBusy}
                      onClick={() => openRejectDialog(item)}
                      className="rounded-xl bg-rose-600 px-3 py-1.5 text-xs font-bold text-white hover:bg-rose-700 disabled:opacity-50 cursor-pointer"
                    >
                      Reject
                    </button>
                  </>
                )}
                {item.approvalStatus === 'APPROVED' && (
                  <button
                    type="button"
                    disabled={isBusy}
                    onClick={() => togglePublish(item)}
                    className="rounded-xl border border-blue-200 bg-blue-50 px-3 py-1.5 text-xs font-bold text-blue-700 hover:bg-blue-100 disabled:opacity-50 cursor-pointer"
                  >
                    {item.published === false ? 'Publish' : 'Unpublish'}
                  </button>
                )}
                <button
                  type="button"
                  disabled={
                    isBusy ||
                    (!item.isFeatured && (featuredCount >= MAX_FEATURED || !isEligibleForFeatured(item)))
                  }
                  onClick={() => toggleFeatured(item)}
                  title={
                    !item.isFeatured && !isEligibleForFeatured(item)
                      ? 'Only approved, published listings with verified owners can be featured'
                      : !item.isFeatured && featuredCount >= MAX_FEATURED
                        ? 'Max 6 featured PGs limit reached'
                        : undefined
                  }
                  className={`rounded-xl border px-3 py-1.5 text-xs font-bold disabled:opacity-50 cursor-pointer ${
                    item.isFeatured
                      ? 'border-amber-300 bg-amber-100 text-amber-900 hover:bg-amber-200'
                      : 'border-slate-200 bg-white text-slate-700 hover:bg-amber-50'
                  }`}
                >
                  {item.isFeatured ? 'Unfeature' : 'Feature'}
                </button>
                <button
                  type="button"
                  disabled={isBusy}
                  onClick={() => deletePG(item)}
                  className="rounded-xl border border-rose-200 bg-rose-50 px-3 py-1.5 text-xs font-bold text-rose-700 hover:bg-rose-100 disabled:opacity-50 cursor-pointer"
                >
                  Delete
                </button>
              </div>
            </div>
          </div>
        );
      })}

      {/* DETAILS MODAL */}
      {selectedPG && (
        <PGDetailsModal
          pg={selectedPG}
          onClose={() => setSelectedPG(null)}
          onApprove={selectedPG.approvalStatus === 'PENDING' ? () => approve(selectedPG) : undefined}
          onReject={selectedPG.approvalStatus === 'PENDING' ? () => openRejectDialog(selectedPG) : undefined}
        />
      )}

      {/* MANDATORY REJECTION REASON MODAL */}
      {rejectingTarget && (
        <div
          className="fixed inset-0 z-[60] flex items-center justify-center bg-black/60 p-4"
          onClick={() => setRejectingTarget(null)}
        >
          <div
            className="w-full max-w-md rounded-2xl bg-white p-6 shadow-2xl space-y-4"
            onClick={(e) => e.stopPropagation()}
          >
            <h3 className="text-lg font-black text-slate-900">Reject PG Listing</h3>
            <p className="text-xs font-medium text-slate-600">
              A rejection reason is <strong>mandatory</strong> and will be shown clearly to the owner on their panel.
            </p>
            <textarea
              rows={4}
              maxLength={1000}
              value={rejectReason}
              onChange={(e) => setRejectReason(e.target.value)}
              placeholder="Explain why this listing is being rejected (e.g. blurry photos, incorrect address)..."
              className="w-full rounded-xl border border-slate-200 p-3 text-xs font-semibold outline-none focus:border-rose-500"
            />
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setRejectingTarget(null)}
                className="rounded-xl border border-slate-200 px-4 py-2 text-xs font-bold text-slate-600 cursor-pointer"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={!rejectReason.trim() || actionState.type === 'reject'}
                onClick={reject}
                className="rounded-xl bg-rose-600 px-4 py-2 text-xs font-bold text-white hover:bg-rose-700 disabled:opacity-50 cursor-pointer"
              >
                Confirm Reject
              </button>
            </div>
          </div>
        </div>
      )}

      {/* CREATE / EDIT MODAL */}
      {editorMode && (
        <div
          className="fixed inset-0 z-[60] flex items-center justify-center overflow-y-auto bg-black/60 p-4"
          onClick={() => setEditorMode(null)}
        >
          <form
            onSubmit={handleSaveEditor}
            onClick={(e) => e.stopPropagation()}
            className="my-8 w-full max-w-2xl rounded-3xl bg-white p-6 shadow-2xl space-y-4"
          >
            <div className="flex items-center justify-between border-b border-slate-100 pb-3">
              <h3 className="text-lg font-black text-slate-900">
                {editorMode === 'edit' ? `Edit Listing: ${editingPg?.pgName}` : 'Create New PG Listing'}
              </h3>
              <button type="button" onClick={() => setEditorMode(null)} className="text-slate-400 hover:text-slate-800 cursor-pointer">✕</button>
            </div>

            {editorError && (
              <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs font-bold text-rose-700">
                <p>{editorError}</p>
                {editorConflict && editingPg && (
                  <button
                    type="button"
                    disabled={actionState.type === 'save'}
                    onClick={() => void reloadEditingListing()}
                    className="mt-2 inline-flex items-center rounded-lg border border-rose-200 bg-white px-3 py-1.5 text-xs font-bold text-rose-700 hover:bg-rose-50 disabled:opacity-50 cursor-pointer"
                  >
                    Reload Latest Listing
                  </button>
                )}
              </div>
            )}

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <input required placeholder="PG Name" value={form.pgName} onChange={(e) => setForm({ ...form, pgName: e.target.value })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold" />
              <select value={form.propertyType} onChange={(e) => setForm({ ...form, propertyType: e.target.value as PropertyType })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold">
                <option value="PG">PG</option>
                <option value="ROOM">ROOM</option>
                <option value="FLAT">FLAT</option>
              </select>
              <select value={form.category} onChange={(e) => setForm({ ...form, category: e.target.value as EditFormState['category'] })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold">
                <option value="HOSTEL">HOSTEL</option>
                <option value="BOYS">BOYS</option>
                <option value="GIRLS">GIRLS</option>
                <option value="CO_LIVING">CO_LIVING</option>
              </select>
              <select value={form.gender} onChange={(e) => setForm({ ...form, gender: e.target.value as EditFormState['gender'] })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold">
                <option value="MALE">MALE</option>
                <option value="FEMALE">FEMALE</option>
                <option value="UNISEX">UNISEX</option>
              </select>
              <select value={form.roomType} onChange={(e) => setForm({ ...form, roomType: e.target.value as EditFormState['roomType'] })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold">
                <option value="SINGLE">SINGLE</option>
                <option value="DOUBLE">DOUBLE</option>
                <option value="TRIPLE">TRIPLE</option>
                <option value="FOUR_SHARING">FOUR_SHARING</option>
              </select>
              <input required type="number" min="1" placeholder="Monthly Rent (₹)" value={form.rent} onChange={(e) => setForm({ ...form, rent: e.target.value })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold" />
              <input type="number" min="0" placeholder="Security Deposit (₹)" value={form.securityDeposit} onChange={(e) => setForm({ ...form, securityDeposit: e.target.value })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold" />
              <input required placeholder="Notice Period" value={form.noticePeriod} onChange={(e) => setForm({ ...form, noticePeriod: e.target.value })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold" />
              <input required placeholder="Full Address" value={form.address} onChange={(e) => setForm({ ...form, address: e.target.value })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold sm:col-span-2" />
              <input required placeholder="Landmark" value={form.landmark} onChange={(e) => setForm({ ...form, landmark: e.target.value })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold" />
              <input required placeholder="Pincode (6 digits)" maxLength={6} value={form.pincode} onChange={(e) => setForm({ ...form, pincode: e.target.value.replace(/\D/g, '').slice(0, 6) })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold" />
              <input required placeholder="City" value={form.city} onChange={(e) => setForm({ ...form, city: e.target.value })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold" />
              <input required placeholder="State" value={form.state} onChange={(e) => setForm({ ...form, state: e.target.value })} className="rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold" />
            </div>

            <textarea placeholder="Description" rows={2} value={form.description} onChange={(e) => setForm({ ...form, description: e.target.value })} className="w-full rounded-xl border border-slate-200 px-3 py-2 text-xs font-semibold" />

            <div className="flex flex-wrap gap-3 text-xs font-bold text-slate-700">
              {([
                ['foodAvailable', 'Food'],
                ['wifiAvailable', 'Wi-Fi'],
                ['acAvailable', 'AC'],
                ['parkingAvailable', 'Parking'],
                ['laundryAvailable', 'Laundry'],
                ['powerBackup', 'Power Backup'],
              ] as const).map(([key, label]) => (
                <label key={key} className="inline-flex items-center gap-1.5 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={form[key]}
                    onChange={(e) => setForm({ ...form, [key]: e.target.checked })}
                  />
                  <span>{label}</span>
                </label>
              ))}
            </div>

            <div className="flex justify-end gap-2 border-t border-slate-100 pt-3">
              <button type="button" onClick={() => setEditorMode(null)} className="rounded-xl border border-slate-200 px-4 py-2 text-xs font-bold text-slate-600 cursor-pointer">
                Cancel
              </button>
              <button type="submit" disabled={actionState.type === 'save'} className="rounded-xl bg-[#059669] px-5 py-2 text-xs font-bold text-white hover:bg-[#047857] disabled:opacity-50 cursor-pointer">
                {actionState.type === 'save' ? 'Saving...' : editorMode === 'edit' ? 'Save Changes' : 'Create Listing'}
              </button>
            </div>
          </form>
        </div>
      )}
    </div>
  );
}
