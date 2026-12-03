import React, { useState } from 'react';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import api from '../api/client';
import {
  InventoryRecord,
  InventoryMovement,
  CommercePageResponse,
} from '../types';
import {
  Boxes,
  AlertTriangle,
  SlidersHorizontal,
  History,
  X,
} from 'lucide-react';

export const Inventory: React.FC = () => {
  const queryClient = useQueryClient();
  const [selectedSku, setSelectedSku] = useState<string | null>(null);
  const [lowStockOnly, setLowStockOnly] = useState(false);
  const [adjustModal, setAdjustModal] = useState<{ sku: string; currentOnHand: number } | null>(null);
  const [newOnHand, setNewOnHand] = useState(0);
  const [reasonCode, setReasonCode] = useState('CYCLE_COUNT_RECONCILIATION');

  const { data: inventoryPage, isLoading } = useQuery<CommercePageResponse<InventoryRecord>>({
    queryKey: ['inventory'],
    queryFn: async () => {
      const res = await api.get<CommercePageResponse<InventoryRecord>>('/inventory?page=0&size=50');
      return res.data;
    },
  });

  const { data: lowStockItems = [] } = useQuery<InventoryRecord[]>({
    queryKey: ['inventory-low-stock'],
    queryFn: async () => {
      const res = await api.get<InventoryRecord[]>('/inventory/low-stock?threshold=10');
      return res.data;
    },
  });

  const { data: movementsPage } = useQuery<CommercePageResponse<InventoryMovement>>({
    queryKey: ['inventory-movements', selectedSku],
    enabled: !!selectedSku,
    queryFn: async () => {
      const res = await api.get<CommercePageResponse<InventoryMovement>>(
        `/inventory/${encodeURIComponent(selectedSku!)}/movements?page=0&size=15`
      );
      return res.data;
    },
  });

  const adjustMutation = useMutation({
    mutationFn: async () => {
      const res = await api.post<InventoryRecord>('/inventory/adjust', {
        sku: adjustModal!.sku,
        newOnHand,
        reasonCode,
      });
      return res.data;
    },
    onSuccess: (updated) => {
      queryClient.invalidateQueries({ queryKey: ['inventory'] });
      queryClient.invalidateQueries({ queryKey: ['inventory-low-stock'] });
      queryClient.invalidateQueries({ queryKey: ['inventory-movements', updated.sku] });
      queryClient.invalidateQueries({ queryKey: ['products'] });
      setAdjustModal(null);
    },
  });

  const displayedRows = lowStockOnly ? lowStockItems : inventoryPage?.content ?? [];

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 tracking-tight">Warehouse Inventory Ledger</h2>
          <p className="text-xs text-slate-500">
            Real-time on-hand, reserved, and available quantities synchronized with PO receipts and checkout locks
          </p>
        </div>

        <button
          onClick={() => setLowStockOnly((v) => !v)}
          className={`inline-flex items-center gap-2 px-3.5 py-2 rounded-lg text-xs font-semibold border transition-colors ${
            lowStockOnly
              ? 'bg-amber-600 text-white border-amber-700'
              : 'bg-white text-slate-700 border-slate-200 hover:bg-amber-50'
          }`}
        >
          <AlertTriangle className="w-4 h-4" />
          <span>Low Stock Alerts ({lowStockItems.length})</span>
        </button>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6 items-start">
        <div className="lg:col-span-2 bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-slate-50 text-slate-600 border-b border-slate-200 uppercase font-semibold">
                <tr>
                  <th className="py-3 px-4">SKU</th>
                  <th className="py-3 px-4 text-right">On Hand</th>
                  <th className="py-3 px-4 text-right">Reserved</th>
                  <th className="py-3 px-4 text-right">Available</th>
                  <th className="py-3 px-4 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {isLoading ? (
                  <tr>
                    <td colSpan={5} className="py-8 text-center text-slate-400">
                      Loading warehouse inventory...
                    </td>
                  </tr>
                ) : displayedRows.length > 0 ? (
                  displayedRows.map((row) => (
                    <tr
                      key={row.id}
                      onClick={() => setSelectedSku(row.sku)}
                      className={`cursor-pointer transition-colors ${
                        selectedSku === row.sku ? 'bg-emerald-50/50' : 'hover:bg-slate-50/80'
                      }`}
                    >
                      <td className="py-3.5 px-4 font-mono font-bold text-slate-900">{row.sku}</td>
                      <td className="py-3.5 px-4 text-right font-mono">{row.onHand}</td>
                      <td className="py-3.5 px-4 text-right font-mono text-amber-700">{row.reserved}</td>
                      <td className="py-3.5 px-4 text-right font-mono">
                        <span
                          className={`px-2 py-0.5 rounded-full text-[11px] font-bold border ${
                            row.available <= 10
                              ? 'bg-rose-50 text-rose-700 border-rose-200'
                              : 'bg-emerald-50 text-emerald-700 border-emerald-200'
                          }`}
                        >
                          {row.available}
                        </span>
                      </td>
                      <td className="py-3.5 px-4 text-right" onClick={(e) => e.stopPropagation()}>
                        <div className="inline-flex items-center gap-1.5">
                          <button
                            onClick={() => {
                              setAdjustModal({ sku: row.sku, currentOnHand: row.onHand });
                              setNewOnHand(row.onHand);
                            }}
                            className="inline-flex items-center gap-1 px-2.5 py-1 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded text-[11px] font-semibold"
                          >
                            <SlidersHorizontal className="w-3 h-3" />
                            <span>Adjust</span>
                          </button>
                          <button
                            onClick={() => setSelectedSku(row.sku)}
                            className="inline-flex items-center gap-1 px-2.5 py-1 bg-indigo-50 hover:bg-indigo-100 text-indigo-700 rounded text-[11px] font-semibold"
                          >
                            <History className="w-3 h-3" />
                            <span>Ledger</span>
                          </button>
                        </div>
                      </td>
                    </tr>
                  ))
                ) : (
                  <tr>
                    <td colSpan={5} className="py-8 text-center text-slate-400">
                      No SKU records found.
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
        </div>

        {/* SKU Movement History Panel */}
        <div className="bg-white rounded-xl border border-slate-200 shadow-sm p-5 space-y-4">
          <div className="flex items-center gap-2 pb-3 border-b border-slate-100">
            <Boxes className="w-4 h-4 text-indigo-600" />
            <div>
              <h3 className="font-bold text-sm text-slate-900">Stock Movement Audit</h3>
              <p className="text-[11px] text-slate-500 font-mono">{selectedSku || 'Select a SKU row'}</p>
            </div>
          </div>

          {selectedSku && movementsPage?.content ? (
            movementsPage.content.length > 0 ? (
              <div className="space-y-2.5 max-h-96 overflow-y-auto pr-1">
                {movementsPage.content.map((m) => (
                  <div key={m.id} className="p-3 bg-slate-50 border border-slate-200 rounded-lg text-xs space-y-1">
                    <div className="flex items-center justify-between">
                      <span className="font-semibold text-slate-800">{m.reasonCode}</span>
                      <span
                        className={`font-mono font-bold ${
                          m.quantityChange >= 0 ? 'text-emerald-700' : 'text-rose-700'
                        }`}
                      >
                        {m.quantityChange >= 0 ? `+${m.quantityChange}` : m.quantityChange}
                      </span>
                    </div>
                    <p className="text-[11px] text-slate-500 font-mono">
                      On Hand: {m.previousOnHand} -&gt; {m.newOnHand}
                    </p>
                    <p className="text-[10px] text-slate-400">
                      By {m.performedBy} • {new Date(m.createdAt).toLocaleString()}
                    </p>
                  </div>
                ))}
              </div>
            ) : (
              <p className="text-xs text-slate-400 py-6 text-center">No movements recorded yet for {selectedSku}.</p>
            )
          ) : (
            <p className="text-xs text-slate-400 py-8 text-center">
              Click any SKU row to inspect its audit movement ledger.
            </p>
          )}
        </div>
      </div>

      {/* Adjust Stock Modal */}
      {adjustModal && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm flex items-center justify-center p-4 z-50">
          <div className="bg-white rounded-2xl max-w-sm w-full p-6 shadow-2xl border border-slate-200">
            <div className="flex items-center justify-between pb-3 border-b border-slate-100">
              <h3 className="font-bold text-base text-slate-900">Adjust Inventory: {adjustModal.sku}</h3>
              <button onClick={() => setAdjustModal(null)} className="text-slate-400 hover:text-slate-600">
                <X className="w-4 h-4" />
              </button>
            </div>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                adjustMutation.mutate();
              }}
              className="mt-4 space-y-3"
            >
              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">New On-Hand Quantity</label>
                <input
                  type="number"
                  min="0"
                  required
                  value={newOnHand}
                  onChange={(e) => setNewOnHand(parseInt(e.target.value) || 0)}
                  className="w-full p-2 text-xs font-mono bg-slate-50 border border-slate-200 rounded-lg"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">Reason Code</label>
                <input
                  required
                  value={reasonCode}
                  onChange={(e) => setReasonCode(e.target.value)}
                  className="w-full p-2 text-xs bg-slate-50 border border-slate-200 rounded-lg"
                />
              </div>
              <div className="flex justify-end gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => setAdjustModal(null)}
                  className="px-3 py-1.5 text-xs font-semibold text-slate-600 hover:bg-slate-100 rounded-lg"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={adjustMutation.isPending}
                  className="px-4 py-1.5 text-xs font-semibold bg-emerald-600 hover:bg-emerald-700 text-white rounded-lg"
                >
                  {adjustMutation.isPending ? 'Updating...' : 'Apply Adjustment'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
