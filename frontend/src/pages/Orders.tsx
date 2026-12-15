import React, { useState } from 'react';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import api from '../api/client';
import { extractApiErrorMessage } from '../api/errors';
import { useAuth } from '../context/AuthContext';
import {
  Order,
  Shipment,
  ReturnRequest,
  CommercePageResponse,
} from '../types';
import {
  Truck,
  CreditCard,
  RotateCcw,
  CheckCircle2,
  XCircle,
  Package,
  X,
} from 'lucide-react';

export const Orders: React.FC = () => {
  const queryClient = useQueryClient();
  const { hasRole } = useAuth();
  const isOpsOrSeller = hasRole(['OWNER', 'ADMIN', 'SELLER', 'OPERATOR']);
  const isSeller = hasRole(['SELLER']);
  const canFulfil = hasRole(['ADMIN', 'SELLER']);

  const [activeTab, setActiveTab] = useState<'orders' | 'returns'>('orders');
  const [selectedOrder, setSelectedOrder] = useState<Order | null>(null);
  const [shipModalOrder, setShipModalOrder] = useState<Order | null>(null);
  const [returnModalOrder, setReturnModalOrder] = useState<Order | null>(null);
  const [returnSellerId, setReturnSellerId] = useState('');
  const [carrier, setCarrier] = useState('DHL Express');
  const [trackingNumber, setTrackingNumber] = useState('TRK-902100');
  const [returnReason, setReturnReason] = useState('Item arrived with damaged packaging');
  const [notice, setNotice] = useState<string | null>(null);
  const returnSellerOptions = returnModalOrder
    ? [...new Map(returnModalOrder.items.map((item) => [item.sellerId, item.storeName])).entries()]
        .map(([sellerId, storeName]) => ({ sellerId, storeName }))
    : [];
  const selectedReturnSellerId = returnSellerOptions.some((seller) => seller.sellerId === returnSellerId)
    ? returnSellerId
    : returnSellerOptions[0]?.sellerId;

  const ordersEndpoint = isOpsOrSeller ? '/orders/manage?page=0&size=25' : '/orders?page=0&size=25';
  const returnsEndpoint = canFulfil ? '/returns/seller' : '/returns';

  const { data: ordersPage, isLoading } = useQuery<CommercePageResponse<Order>>({
    queryKey: ['orders', ordersEndpoint],
    queryFn: async () => {
      const res = await api.get<CommercePageResponse<Order>>(ordersEndpoint);
      return res.data;
    },
  });

  const { data: returns = [] } = useQuery<ReturnRequest[]>({
    queryKey: ['returns', returnsEndpoint],
    queryFn: async () => {
      const res = await api.get<ReturnRequest[]>(returnsEndpoint);
      return res.data;
    },
  });

  const { data: sellerShipments = [] } = useQuery<Shipment[]>({
    queryKey: ['seller-shipments'],
    enabled: isSeller,
    queryFn: async () => {
      const res = await api.get<Shipment[]>('/fulfilment/seller');
      return res.data;
    },
  });

  const { data: orderShipments = [] } = useQuery<Shipment[]>({
    queryKey: ['shipments', selectedOrder?.id],
    enabled: !!selectedOrder,
    queryFn: async () => {
      const res = await api.get<Shipment[]>(`/fulfilment/orders/${selectedOrder!.id}/shipments`);
      return res.data;
    },
  });

  const canCreateShipment = (order: Order) => {
    if (!canFulfil) return false;
    if (order.status === 'CONFIRMED' || order.status === 'PROCESSING') {
      if (isSeller) {
        return !sellerShipments.some((shipment) => shipment.orderId === order.id);
      }
      return true;
    }
    if (order.status !== 'SHIPPED') return false;

    if (isSeller) {
      return !sellerShipments.some((shipment) => shipment.orderId === order.id);
    }
    if (selectedOrder?.id !== order.id) {
      return false;
    }
    const sellerIds = new Set(order.items.map((item) => item.sellerId));
    const dispatchedSellerIds = new Set(orderShipments.map((shipment) => shipment.sellerId));
    return [...sellerIds].some((sellerId) => !dispatchedSellerIds.has(sellerId));
  };

  const payOrderMutation = useMutation({
    mutationFn: async (orderId: string) => {
      await api.post('/payments/initiate', { orderId });
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['orders'] });
      queryClient.invalidateQueries({ queryKey: ['inventory'] });
      setNotice('Payment captured and order confirmed.');
    },
    onError: (err: any) => setNotice(extractApiErrorMessage(err, 'Payment initiation failed')),
  });

  const cancelOrderMutation = useMutation({
    mutationFn: async (orderId: string) => {
      await api.post(`/orders/${orderId}/cancel`, { reason: 'Cancelled via Operations Console' });
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['orders'] });
      queryClient.invalidateQueries({ queryKey: ['inventory'] });
      setNotice('Order cancelled and reserved stock released.');
    },
    onError: (err: any) => setNotice(extractApiErrorMessage(err, 'Unable to cancel order')),
  });

  const createShipmentMutation = useMutation({
    mutationFn: async () => {
      await api.post('/fulfilment/shipments', {
        orderId: shipModalOrder!.id,
        carrier,
        trackingNumber,
      });
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['orders'] });
      queryClient.invalidateQueries({ queryKey: ['shipments'] });
      queryClient.invalidateQueries({ queryKey: ['seller-shipments'] });
      setShipModalOrder(null);
      setNotice('Shipment dispatched cleanly.');
    },
    onError: (err: any) => setNotice(extractApiErrorMessage(err, 'Shipment creation failed')),
  });

  const markDeliveredMutation = useMutation({
    mutationFn: async (shipmentId: string) => {
      await api.post(`/fulfilment/shipments/${shipmentId}/delivered`);
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['orders'] });
      queryClient.invalidateQueries({ queryKey: ['shipments'] });
      queryClient.invalidateQueries({ queryKey: ['seller-shipments'] });
      setNotice('Shipment confirmed delivered.');
    },
    onError: (err: any) => setNotice(extractApiErrorMessage(err, 'Unable to confirm delivery')),
  });

  const requestReturnMutation = useMutation({
    mutationFn: async () => {
      await api.post('/returns', {
        orderId: returnModalOrder!.id,
        sellerId: selectedReturnSellerId,
        reason: returnReason,
      });
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['orders'] });
      queryClient.invalidateQueries({ queryKey: ['returns'] });
      setReturnModalOrder(null);
      setNotice('Return request submitted.');
    },
    onError: (err: any) => setNotice(extractApiErrorMessage(err, 'Return request failed')),
  });

  const processReturnMutation = useMutation({
    mutationFn: async ({
      id,
      action,
      orderId,
      amount,
    }: {
      id: string;
      action: 'APPROVE' | 'REJECT' | 'RESTOCK' | 'REFUND';
      orderId: string;
      amount?: number;
    }) => {
      if (action === 'APPROVE') {
        await api.post(`/returns/${id}/decision`, { approved: true, comments: 'Approved via console' });
      } else if (action === 'REJECT') {
        await api.post(`/returns/${id}/decision`, { approved: false, comments: 'Rejected via console' });
      } else if (action === 'RESTOCK') {
        await api.post(`/returns/${id}/receive`, { restockDecision: 'RESTOCK' });
      } else if (action === 'REFUND') {
        await api.post('/returns/refunds', {
          orderId,
          returnRequestId: id,
          amount,
          reason: 'Return verified & restocked',
        });
      }
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['returns'] });
      queryClient.invalidateQueries({ queryKey: ['orders'] });
      queryClient.invalidateQueries({ queryKey: ['inventory'] });
      setNotice('Return workflow updated.');
    },
    onError: (err: any) => setNotice(extractApiErrorMessage(err, 'Action failed')),
  });

  const statusBadge = (status: string) => {
    switch (status) {
      case 'CONFIRMED':
      case 'DELIVERED':
      case 'COMPLETED':
        return 'bg-emerald-50 text-emerald-700 border-emerald-200';
      case 'SHIPPED':
        return 'bg-blue-50 text-blue-700 border-blue-200';
      case 'PENDING_PAYMENT':
        return 'bg-amber-50 text-amber-700 border-amber-200';
      case 'CANCELLED':
      case 'REJECTED':
        return 'bg-rose-50 text-rose-700 border-rose-200';
      default:
        return 'bg-slate-100 text-slate-700 border-slate-200';
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 tracking-tight">Orders, Fulfilment &amp; Returns</h2>
          <p className="text-xs text-slate-500">
            Track customer orders, carrier shipments, return authorizations, and warehouse restock refunds
          </p>
        </div>

        <div className="inline-flex bg-white p-1 rounded-lg border border-slate-200 shadow-xs">
          <button
            onClick={() => setActiveTab('orders')}
            className={`px-3.5 py-1.5 rounded-md text-xs font-semibold transition-colors ${
              activeTab === 'orders' ? 'bg-slate-900 text-white' : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            Orders ({ordersPage?.totalElements ?? 0})
          </button>
          <button
            onClick={() => setActiveTab('returns')}
            className={`px-3.5 py-1.5 rounded-md text-xs font-semibold transition-colors ${
              activeTab === 'returns' ? 'bg-slate-900 text-white' : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            Returns &amp; Refunds ({returns.length})
          </button>
        </div>
      </div>

      {notice && (
        <div className="p-3 bg-emerald-50 border border-emerald-200 rounded-xl text-xs font-medium text-emerald-800 flex items-center justify-between">
          <span>{notice}</span>
          <button onClick={() => setNotice(null)}>
            <X className="w-3.5 h-3.5" />
          </button>
        </div>
      )}

      {activeTab === 'orders' ? (
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-6 items-start">
          <div className="lg:col-span-2 bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs">
                <thead className="bg-slate-50 text-slate-600 border-b border-slate-200 uppercase font-semibold">
                  <tr>
                    <th className="py-3 px-4">Order #</th>
                    <th className="py-3 px-4">Items</th>
                    <th className="py-3 px-4 text-right">{isSeller ? 'Your subtotal' : 'Total'}</th>
                    <th className="py-3 px-4">Status</th>
                    <th className="py-3 px-4 text-right">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {isLoading ? (
                    <tr>
                      <td colSpan={5} className="py-8 text-center text-slate-400">
                        Loading orders...
                      </td>
                    </tr>
                  ) : ordersPage?.content && ordersPage.content.length > 0 ? (
                    ordersPage.content.map((order) => (
                      <tr
                        key={order.id}
                        onClick={() => setSelectedOrder(order)}
                        className={`cursor-pointer transition-colors ${
                          selectedOrder?.id === order.id ? 'bg-emerald-50/50' : 'hover:bg-slate-50/80'
                        }`}
                      >
                        <td className="py-3.5 px-4 font-mono font-bold text-slate-900">{order.orderNumber}</td>
                        <td className="py-3.5 px-4 text-slate-600">
                          {order.items.map((i) => `${i.quantity}x ${i.sku}`).join(', ')}
                        </td>
                        <td className="py-3.5 px-4 text-right font-mono font-bold text-slate-900">
                          {order.currency} {Number(order.totalAmount).toFixed(2)}
                        </td>
                        <td className="py-3.5 px-4">
                          <span className={`px-2 py-0.5 text-[10px] font-bold rounded-full border ${statusBadge(order.status)}`}>
                            {order.status}
                          </span>
                        </td>
                        <td className="py-3.5 px-4 text-right" onClick={(e) => e.stopPropagation()}>
                          <div className="inline-flex items-center gap-1.5">
                            {order.status === 'PENDING_PAYMENT' && (
                              <>
                                <button
                                  onClick={() => payOrderMutation.mutate(order.id)}
                                  className="inline-flex items-center gap-1 px-2 py-1 bg-emerald-600 hover:bg-emerald-700 text-white rounded text-[11px] font-semibold"
                                >
                                  <CreditCard className="w-3 h-3" />
                                  <span>Pay</span>
                                </button>
                                <button
                                  onClick={() => cancelOrderMutation.mutate(order.id)}
                                  className="inline-flex items-center gap-1 px-2 py-1 bg-rose-50 hover:bg-rose-100 text-rose-700 rounded text-[11px] font-semibold"
                                >
                                  <XCircle className="w-3 h-3" />
                                  <span>Cancel</span>
                                </button>
                              </>
                            )}
                            {canCreateShipment(order) && (
                              <button
                                onClick={() => setShipModalOrder(order)}
                                className="inline-flex items-center gap-1 px-2 py-1 bg-indigo-600 hover:bg-indigo-700 text-white rounded text-[11px] font-semibold"
                              >
                                <Truck className="w-3 h-3" />
                                <span>Ship</span>
                              </button>
                            )}
                            {order.status === 'DELIVERED' && (
                              <button
                                onClick={() => {
                                  setReturnSellerId('');
                                  setReturnModalOrder(order);
                                }}
                                className="inline-flex items-center gap-1 px-2 py-1 bg-amber-50 hover:bg-amber-100 text-amber-800 rounded text-[11px] font-semibold border border-amber-200"
                              >
                                <RotateCcw className="w-3 h-3" />
                                <span>Return</span>
                              </button>
                            )}
                          </div>
                        </td>
                      </tr>
                    ))
                  ) : (
                    <tr>
                      <td colSpan={5} className="py-8 text-center text-slate-400">
                        No orders recorded yet. Place an order from the Storefront.
                      </td>
                    </tr>
                  )}
                </tbody>
              </table>
            </div>
          </div>

          {/* Order Detail & Tracking Inspector */}
          <div className="bg-white rounded-xl border border-slate-200 shadow-sm p-5 space-y-4">
            <div className="flex items-center gap-2 pb-3 border-b border-slate-100">
              <Package className="w-4 h-4 text-emerald-600" />
              <div>
                <h3 className="font-bold text-sm text-slate-900">Order &amp; Carrier Inspector</h3>
                <p className="text-[11px] text-slate-500 font-mono">
                  {selectedOrder?.orderNumber || 'Select an order row'}
                </p>
              </div>
            </div>

            {selectedOrder ? (
              <div className="space-y-4 text-xs">
                <div>
                  <p className="text-[11px] font-bold uppercase text-slate-400">Destination</p>
                  <p className="text-slate-700 mt-0.5">{selectedOrder.shippingAddress}</p>
                </div>

                <div>
                  <p className="text-[11px] font-bold uppercase text-slate-400 mb-1.5">Line Items</p>
                  <div className="space-y-1.5">
                    {selectedOrder.items.map((item) => (
                      <div key={item.id} className="p-2 bg-slate-50 rounded border border-slate-200 flex justify-between">
                        <div>
                          <p className="font-semibold text-slate-800">{item.productTitle}</p>
                          <p className="text-[10px] font-mono text-slate-500">
                            {item.sku} • Qty {item.quantity}
                          </p>
                        </div>
                        <span className="font-mono font-bold">${Number(item.subtotal).toFixed(2)}</span>
                      </div>
                    ))}
                  </div>
                </div>

                <div>
                  <p className="text-[11px] font-bold uppercase text-slate-400 mb-1.5">Shipments</p>
                  {orderShipments.length > 0 ? (
                    <div className="space-y-2">
                      {orderShipments.map((s) => (
                        <div key={s.id} className="p-2.5 bg-slate-50 rounded-lg border border-slate-200 space-y-1">
                          <div className="flex items-center justify-between">
                            <span className="font-semibold text-slate-800">{s.carrier}</span>
                            <span className={`px-2 py-0.5 text-[10px] font-bold rounded-full border ${statusBadge(s.status)}`}>
                              {s.status}
                            </span>
                          </div>
                          <p className="font-mono text-[11px] text-slate-600">{s.trackingNumber}</p>
                          {s.status !== 'DELIVERED' && canFulfil && (
                            <button
                              onClick={() => markDeliveredMutation.mutate(s.id)}
                              className="mt-1 inline-flex items-center gap-1 px-2.5 py-1 bg-emerald-600 hover:bg-emerald-700 text-white rounded text-[11px] font-semibold"
                            >
                              <CheckCircle2 className="w-3 h-3" />
                              <span>Confirm Delivered</span>
                            </button>
                          )}
                        </div>
                      ))}
                    </div>
                  ) : (
                    <p className="text-slate-400">No shipments dispatched yet.</p>
                  )}
                </div>
              </div>
            ) : (
              <p className="text-xs text-slate-400 py-8 text-center">
                Select any order row to inspect line items and carrier tracking.
              </p>
            )}
          </div>
        </div>
      ) : (
        /* Returns Table */
        <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-50 text-slate-600 border-b border-slate-200 uppercase font-semibold">
              <tr>
                <th className="py-3 px-4">Order ID</th>
                <th className="py-3 px-4">Store</th>
                <th className="py-3 px-4">Reason</th>
                <th className="py-3 px-4">Status</th>
                <th className="py-3 px-4">Restock Policy</th>
                <th className="py-3 px-4 text-right">Workflow Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {returns.length > 0 ? (
                returns.map((ret) => (
                  <tr key={ret.id} className="hover:bg-slate-50/70">
                    <td className="py-3.5 px-4 font-mono text-slate-700">{ret.orderId.slice(0, 8)}...</td>
                    <td className="py-3.5 px-4 text-slate-700">{ret.storeName}</td>
                    <td className="py-3.5 px-4 text-slate-700">{ret.reason}</td>
                    <td className="py-3.5 px-4">
                      <span className={`px-2 py-0.5 text-[10px] font-bold rounded-full border ${statusBadge(ret.status)}`}>
                        {ret.status}
                      </span>
                    </td>
                    <td className="py-3.5 px-4 font-mono text-slate-600">{ret.restockDecision || '—'}</td>
                    <td className="py-3.5 px-4 text-right">
                      {canFulfil && (
                        <div className="inline-flex items-center gap-1.5">
                          {ret.status === 'REQUESTED' && (
                            <>
                              <button
                                onClick={() =>
                                  processReturnMutation.mutate({ id: ret.id, action: 'APPROVE', orderId: ret.orderId })
                                }
                                className="px-2.5 py-1 bg-emerald-600 text-white rounded text-[11px] font-semibold"
                              >
                                Approve
                              </button>
                              <button
                                onClick={() =>
                                  processReturnMutation.mutate({ id: ret.id, action: 'REJECT', orderId: ret.orderId })
                                }
                                className="px-2.5 py-1 bg-rose-50 text-rose-700 rounded text-[11px] font-semibold"
                              >
                                Reject
                              </button>
                            </>
                          )}
                          {ret.status === 'APPROVED' && (
                            <button
                              onClick={() =>
                                processReturnMutation.mutate({ id: ret.id, action: 'RESTOCK', orderId: ret.orderId })
                              }
                              className="px-2.5 py-1 bg-indigo-600 text-white rounded text-[11px] font-semibold"
                            >
                              Receive &amp; Restock
                            </button>
                          )}
                          {ret.status === 'RECEIVED' && (
                            (!isSeller || !ret.multiSellerOrder) && (
                              <button
                                onClick={() => processReturnMutation.mutate({
                                  id: ret.id,
                                  action: 'REFUND',
                                  orderId: ret.orderId,
                                  amount: ret.sellerSubtotal,
                                })}
                                className="px-2.5 py-1 bg-teal-600 text-white rounded text-[11px] font-semibold"
                              >
                                Issue {ret.sellerSubtotal.toFixed(2)} Refund
                              </button>
                            )
                          )}
                        </div>
                      )}
                    </td>
                  </tr>
                ))
              ) : (
                <tr>
                  <td colSpan={6} className="py-8 text-center text-slate-400">
                    No return requests found.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      )}

      {/* Dispatch Shipment Modal */}
      {shipModalOrder && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm flex items-center justify-center p-4 z-50">
          <div className="bg-white rounded-2xl max-w-sm w-full p-6 shadow-2xl border border-slate-200">
            <div className="flex items-center justify-between pb-3 border-b border-slate-100">
              <h3 className="font-bold text-base text-slate-900">Dispatch {shipModalOrder.orderNumber}</h3>
              <button onClick={() => setShipModalOrder(null)} className="text-slate-400 hover:text-slate-600">
                <X className="w-4 h-4" />
              </button>
            </div>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                createShipmentMutation.mutate();
              }}
              className="mt-4 space-y-3"
            >
              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">Carrier</label>
                <input
                  required
                  value={carrier}
                  onChange={(e) => setCarrier(e.target.value)}
                  className="w-full p-2 text-xs bg-slate-50 border border-slate-200 rounded-lg"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">Tracking Number</label>
                <input
                  required
                  value={trackingNumber}
                  onChange={(e) => setTrackingNumber(e.target.value)}
                  className="w-full p-2 text-xs font-mono bg-slate-50 border border-slate-200 rounded-lg"
                />
              </div>
              <div className="flex justify-end gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => setShipModalOrder(null)}
                  className="px-3 py-1.5 text-xs font-semibold text-slate-600 hover:bg-slate-100 rounded-lg"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={createShipmentMutation.isPending}
                  className="px-4 py-1.5 text-xs font-semibold bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg"
                >
                  {createShipmentMutation.isPending ? 'Dispatching...' : 'Create Shipment'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Request Return Modal */}
      {returnModalOrder && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm flex items-center justify-center p-4 z-50">
          <div className="bg-white rounded-2xl max-w-sm w-full p-6 shadow-2xl border border-slate-200">
            <div className="flex items-center justify-between pb-3 border-b border-slate-100">
              <h3 className="font-bold text-base text-slate-900">Return {returnModalOrder.orderNumber}</h3>
              <button onClick={() => setReturnModalOrder(null)} className="text-slate-400 hover:text-slate-600">
                <X className="w-4 h-4" />
              </button>
            </div>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                requestReturnMutation.mutate();
              }}
              className="mt-4 space-y-3"
            >
              {returnSellerOptions.length > 1 && (
                <div>
                  <label className="block text-xs font-semibold text-slate-700 mb-1">Store items to return</label>
                  <select
                    required
                    value={selectedReturnSellerId}
                    onChange={(e) => setReturnSellerId(e.target.value)}
                    className="w-full p-2 text-xs bg-slate-50 border border-slate-200 rounded-lg"
                  >
                    {returnSellerOptions.map((seller) => (
                      <option key={seller.sellerId} value={seller.sellerId}>{seller.storeName}</option>
                    ))}
                  </select>
                  <p className="mt-1 text-[10px] text-slate-500">This return covers all items from the selected store.</p>
                </div>
              )}
              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">Return Reason</label>
                <textarea
                  required
                  rows={3}
                  value={returnReason}
                  onChange={(e) => setReturnReason(e.target.value)}
                  className="w-full p-2 text-xs bg-slate-50 border border-slate-200 rounded-lg"
                />
              </div>
              <div className="flex justify-end gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => setReturnModalOrder(null)}
                  className="px-3 py-1.5 text-xs font-semibold text-slate-600 hover:bg-slate-100 rounded-lg"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={requestReturnMutation.isPending}
                  className="px-4 py-1.5 text-xs font-semibold bg-amber-600 hover:bg-amber-700 text-white rounded-lg"
                >
                  Submit Return
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
