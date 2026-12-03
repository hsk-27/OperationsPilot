import React, { useState } from 'react';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import api from '../api/client';
import { useAuth } from '../context/AuthContext';
import {
  Product,
  Category,
  Cart,
  CommercePageResponse,
  Order,
} from '../types';
import {
  ShoppingBag,
  Search,
  Plus,
  Minus,
  Trash2,
  CreditCard,
  Package,
  X,
  CheckCircle2,
  AlertCircle,
} from 'lucide-react';

export const Storefront: React.FC = () => {
  const queryClient = useQueryClient();
  const { hasRole } = useAuth();
  const canCreateProduct = hasRole(['SELLER', 'ADMIN', 'OWNER']);

  const [query, setQuery] = useState('');
  const [selectedCategory, setSelectedCategory] = useState<string>('');
  const [shippingAddress, setShippingAddress] = useState('450 Market Street, Suite 400, San Francisco, CA');
  const [checkoutNotice, setCheckoutNotice] = useState<string | null>(null);
  const [errorNotice, setErrorNotice] = useState<string | null>(null);
  const [isProductModalOpen, setIsProductModalOpen] = useState(false);

  const [newProduct, setNewProduct] = useState({
    categoryId: '',
    sku: '',
    title: '',
    description: '',
    price: 99.0,
    currency: 'USD',
    initialStock: 25,
  });

  const { data: categories = [] } = useQuery<Category[]>({
    queryKey: ['categories'],
    queryFn: async () => {
      const res = await api.get<Category[]>('/categories');
      return res.data;
    },
  });

  const { data: productPage, isLoading: productsLoading } = useQuery<CommercePageResponse<Product>>({
    queryKey: ['products', query, selectedCategory],
    queryFn: async () => {
      const params = new URLSearchParams({ page: '0', size: '24' });
      if (query.trim()) params.set('query', query.trim());
      if (selectedCategory) params.set('categoryId', selectedCategory);
      const res = await api.get<CommercePageResponse<Product>>(`/products?${params.toString()}`);
      return res.data;
    },
  });

  const { data: cart } = useQuery<Cart>({
    queryKey: ['cart'],
    queryFn: async () => {
      const res = await api.get<Cart>('/cart');
      return res.data;
    },
  });

  const addToCartMutation = useMutation({
    mutationFn: async (sku: string) => {
      const res = await api.post<Cart>('/cart/items', { sku, quantity: 1 });
      return res.data;
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['cart'] });
      setErrorNotice(null);
    },
    onError: (err: any) => {
      setErrorNotice(err.response?.data?.detail || err.response?.data?.message || 'Unable to add item to cart');
    },
  });

  const updateCartMutation = useMutation({
    mutationFn: async ({ sku, quantity }: { sku: string; quantity: number }) => {
      if (quantity <= 0) {
        const res = await api.delete<Cart>(`/cart/items/${encodeURIComponent(sku)}`);
        return res.data;
      }
      const res = await api.put<Cart>(`/cart/items/${encodeURIComponent(sku)}`, { quantity });
      return res.data;
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['cart'] }),
  });

  const clearCartMutation = useMutation({
    mutationFn: async () => {
      const res = await api.delete<Cart>('/cart');
      return res.data;
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['cart'] }),
  });

  const checkoutMutation = useMutation({
    mutationFn: async () => {
      const idempotencyKey = `ui-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
      const res = await api.post<Order>(
        '/orders/checkout',
        { shippingAddress },
        { headers: { 'Idempotency-Key': idempotencyKey } }
      );
      const order = res.data;
      await api.post('/payments/initiate', { orderId: order.id });
      return order;
    },
    onSuccess: (order) => {
      queryClient.invalidateQueries({ queryKey: ['cart'] });
      queryClient.invalidateQueries({ queryKey: ['products'] });
      queryClient.invalidateQueries({ queryKey: ['orders'] });
      queryClient.invalidateQueries({ queryKey: ['inventory'] });
      setCheckoutNotice(`Order ${order.orderNumber} placed and payment authorized.`);
      setErrorNotice(null);
    },
    onError: (err: any) => {
      setErrorNotice(err.response?.data?.detail || err.response?.data?.message || 'Checkout failed');
    },
  });

  const createProductMutation = useMutation({
    mutationFn: async () => {
      const res = await api.post<Product>('/seller/products', {
        ...newProduct,
        categoryId: newProduct.categoryId || null,
      });
      return res.data;
    },
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['products'] });
      queryClient.invalidateQueries({ queryKey: ['inventory'] });
      setIsProductModalOpen(false);
      setNewProduct({
        categoryId: '',
        sku: '',
        title: '',
        description: '',
        price: 99.0,
        currency: 'USD',
        initialStock: 25,
      });
    },
    onError: (err: any) => {
      setErrorNotice(err.response?.data?.detail || err.response?.data?.message || 'Failed to publish product');
    },
  });

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 tracking-tight">Commerce Storefront &amp; Catalog</h2>
          <p className="text-xs text-slate-500">
            Browse real-time SKU availability backed by atomic stock reservations and idempotent checkout
          </p>
        </div>
        {canCreateProduct && (
          <button
            onClick={() => setIsProductModalOpen(true)}
            className="inline-flex items-center gap-2 px-4 py-2 bg-emerald-600 hover:bg-emerald-700 text-white rounded-lg text-xs font-semibold shadow-sm"
          >
            <Plus className="w-4 h-4" />
            <span>Add Catalog SKU</span>
          </button>
        )}
      </div>

      {checkoutNotice && (
        <div className="p-3.5 bg-emerald-50 border border-emerald-200 rounded-xl text-xs text-emerald-800 flex items-center justify-between">
          <div className="flex items-center gap-2 font-medium">
            <CheckCircle2 className="w-4 h-4 text-emerald-600" />
            <span>{checkoutNotice}</span>
          </div>
          <Link to="/orders" className="font-bold underline hover:text-emerald-950">
            View Orders
          </Link>
        </div>
      )}

      {errorNotice && (
        <div className="p-3.5 bg-rose-50 border border-rose-200 rounded-xl text-xs text-rose-800 flex items-center justify-between">
          <div className="flex items-center gap-2">
            <AlertCircle className="w-4 h-4 text-rose-600" />
            <span>{errorNotice}</span>
          </div>
          <button onClick={() => setErrorNotice(null)}>
            <X className="w-3.5 h-3.5" />
          </button>
        </div>
      )}

      {/* Search & Category Filter */}
      <div className="bg-white p-4 rounded-xl border border-slate-200 shadow-sm flex flex-wrap items-center gap-3">
        <div className="relative flex-1 min-w-[220px]">
          <Search className="w-4 h-4 text-slate-400 absolute left-3 top-2.5" />
          <input
            type="text"
            placeholder="Search catalog by title or description..."
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            className="w-full pl-9 pr-3 py-2 text-xs bg-slate-50 border border-slate-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-emerald-600"
          />
        </div>
        <div className="flex items-center gap-1.5 flex-wrap">
          <button
            onClick={() => setSelectedCategory('')}
            className={`px-3 py-1.5 rounded-lg text-xs font-medium border transition-colors ${
              selectedCategory === ''
                ? 'bg-slate-900 text-white border-slate-900'
                : 'bg-slate-50 text-slate-600 border-slate-200 hover:bg-slate-100'
            }`}
          >
            All Categories
          </button>
          {categories.map((cat) => (
            <button
              key={cat.id}
              onClick={() => setSelectedCategory(cat.id)}
              className={`px-3 py-1.5 rounded-lg text-xs font-medium border transition-colors ${
                selectedCategory === cat.id
                  ? 'bg-slate-900 text-white border-slate-900'
                  : 'bg-slate-50 text-slate-600 border-slate-200 hover:bg-slate-100'
              }`}
            >
              {cat.name}
            </button>
          ))}
        </div>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6 items-start">
        {/* Product Grid */}
        <div className="lg:col-span-2 grid grid-cols-1 sm:grid-cols-2 gap-4">
          {productsLoading ? (
            <div className="col-span-2 p-10 text-center text-xs text-slate-400 bg-white rounded-xl border border-slate-200">
              Loading catalog products...
            </div>
          ) : productPage?.content && productPage.content.length > 0 ? (
            productPage.content.map((p) => (
              <div
                key={p.id}
                className="bg-white rounded-xl border border-slate-200 p-5 shadow-sm flex flex-col justify-between hover:border-emerald-300 transition-colors"
              >
                <div>
                  <div className="flex items-center justify-between gap-2 mb-2">
                    <span className="font-mono text-[10px] px-2 py-0.5 rounded bg-slate-100 text-slate-700 border border-slate-200">
                      {p.sku}
                    </span>
                    <span
                      className={`text-[10px] font-bold px-2 py-0.5 rounded-full border ${
                        p.availableQuantity > 10
                          ? 'bg-emerald-50 text-emerald-700 border-emerald-200'
                          : p.availableQuantity > 0
                          ? 'bg-amber-50 text-amber-700 border-amber-200'
                          : 'bg-rose-50 text-rose-700 border-rose-200'
                      }`}
                    >
                      {p.availableQuantity} in stock
                    </span>
                  </div>
                  <h3 className="font-bold text-sm text-slate-900">{p.title}</h3>
                  <p className="text-xs text-slate-500 mt-1 line-clamp-2">{p.description}</p>
                  <p className="text-[11px] text-slate-400 mt-2">
                    Vendor: <span className="font-medium text-slate-600">{p.storeName}</span>
                    {p.categoryName ? ` • ${p.categoryName}` : ''}
                  </p>
                </div>

                <div className="mt-4 pt-3 border-t border-slate-100 flex items-center justify-between">
                  <span className="text-base font-bold font-mono text-slate-900">
                    {p.currency} {Number(p.price).toFixed(2)}
                  </span>
                  <button
                    disabled={p.availableQuantity <= 0 || addToCartMutation.isPending}
                    onClick={() => addToCartMutation.mutate(p.sku)}
                    className="inline-flex items-center gap-1.5 px-3 py-1.5 bg-slate-900 hover:bg-emerald-700 disabled:opacity-40 text-white text-xs font-semibold rounded-lg transition-colors"
                  >
                    <ShoppingBag className="w-3.5 h-3.5" />
                    <span>Add to Cart</span>
                  </button>
                </div>
              </div>
            ))
          ) : (
            <div className="col-span-2 p-10 text-center text-xs text-slate-400 bg-white rounded-xl border border-slate-200">
              No active products match your filter.
            </div>
          )}
        </div>

        {/* Cart & Checkout Drawer */}
        <div className="bg-white rounded-xl border border-slate-200 shadow-sm p-5 sticky top-6 space-y-4">
          <div className="flex items-center justify-between pb-3 border-b border-slate-100">
            <div className="flex items-center gap-2">
              <ShoppingBag className="w-4 h-4 text-emerald-600" />
              <h3 className="font-bold text-sm text-slate-900">Active Cart</h3>
              <span className="px-2 py-0.5 text-[10px] font-bold bg-slate-100 text-slate-700 rounded-full">
                {cart?.totalItems ?? 0}
              </span>
            </div>
            {cart && cart.items.length > 0 && (
              <button
                onClick={() => clearCartMutation.mutate()}
                className="text-[11px] text-rose-600 hover:underline font-medium"
              >
                Clear
              </button>
            )}
          </div>

          {cart && cart.items.length > 0 ? (
            <>
              <div className="space-y-3 max-h-64 overflow-y-auto pr-1">
                {cart.items.map((item) => (
                  <div key={item.id} className="p-2.5 bg-slate-50 rounded-lg border border-slate-200 text-xs">
                    <div className="flex items-start justify-between gap-2">
                      <div>
                        <p className="font-semibold text-slate-800">{item.title}</p>
                        <p className="font-mono text-[10px] text-slate-500">{item.sku}</p>
                      </div>
                      <button
                        onClick={() => updateCartMutation.mutate({ sku: item.sku, quantity: 0 })}
                        className="text-slate-400 hover:text-rose-600"
                      >
                        <Trash2 className="w-3.5 h-3.5" />
                      </button>
                    </div>
                    <div className="flex items-center justify-between mt-2">
                      <div className="flex items-center gap-1.5">
                        <button
                          onClick={() => updateCartMutation.mutate({ sku: item.sku, quantity: item.quantity - 1 })}
                          className="p-1 bg-white border border-slate-200 rounded hover:bg-slate-100"
                        >
                          <Minus className="w-3 h-3" />
                        </button>
                        <span className="font-mono font-bold px-1.5">{item.quantity}</span>
                        <button
                          onClick={() => updateCartMutation.mutate({ sku: item.sku, quantity: item.quantity + 1 })}
                          className="p-1 bg-white border border-slate-200 rounded hover:bg-slate-100"
                        >
                          <Plus className="w-3 h-3" />
                        </button>
                      </div>
                      <span className="font-mono font-bold text-slate-900">
                        {item.currency} {Number(item.itemTotal).toFixed(2)}
                      </span>
                    </div>
                  </div>
                ))}
              </div>

              <div className="pt-3 border-t border-slate-100 space-y-3">
                <div className="flex items-center justify-between text-sm font-bold text-slate-900">
                  <span>Order Total</span>
                  <span className="font-mono">
                    {cart.currency} {Number(cart.totalAmount).toFixed(2)}
                  </span>
                </div>

                <div>
                  <label className="block text-[11px] font-semibold text-slate-600 mb-1">
                    Shipping Destination
                  </label>
                  <input
                    type="text"
                    value={shippingAddress}
                    onChange={(e) => setShippingAddress(e.target.value)}
                    className="w-full p-2 text-xs bg-slate-50 border border-slate-200 rounded-lg focus:ring-2 focus:ring-emerald-600"
                  />
                </div>

                <button
                  disabled={checkoutMutation.isPending || !shippingAddress.trim()}
                  onClick={() => checkoutMutation.mutate()}
                  className="w-full py-2.5 px-4 bg-emerald-600 hover:bg-emerald-700 disabled:opacity-50 text-white rounded-lg text-xs font-bold flex items-center justify-center gap-2 transition-colors shadow-sm"
                >
                  <CreditCard className="w-4 h-4" />
                  <span>{checkoutMutation.isPending ? 'Processing Checkout...' : 'Place & Pay Order'}</span>
                </button>
              </div>
            </>
          ) : (
            <div className="py-8 text-center text-xs text-slate-400 space-y-2">
              <Package className="w-8 h-8 mx-auto text-slate-300" />
              <p>Your cart is empty. Add products from the catalog.</p>
            </div>
          )}
        </div>
      </div>

      {/* Add Catalog SKU Modal */}
      {isProductModalOpen && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm flex items-center justify-center p-4 z-50">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-200">
            <div className="flex items-center justify-between pb-3 border-b border-slate-100">
              <h3 className="font-bold text-base text-slate-900">Publish Catalog SKU</h3>
              <button onClick={() => setIsProductModalOpen(false)} className="text-slate-400 hover:text-slate-600">
                <X className="w-4 h-4" />
              </button>
            </div>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                createProductMutation.mutate();
              }}
              className="mt-4 space-y-3"
            >
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block text-xs font-semibold text-slate-700 mb-1">SKU</label>
                  <input
                    required
                    placeholder="SKU-DOCK-USB4"
                    value={newProduct.sku}
                    onChange={(e) => setNewProduct({ ...newProduct, sku: e.target.value })}
                    className="w-full p-2 text-xs font-mono bg-slate-50 border border-slate-200 rounded-lg"
                  />
                </div>
                <div>
                  <label className="block text-xs font-semibold text-slate-700 mb-1">Category</label>
                  <select
                    value={newProduct.categoryId}
                    onChange={(e) => setNewProduct({ ...newProduct, categoryId: e.target.value })}
                    className="w-full p-2 text-xs bg-slate-50 border border-slate-200 rounded-lg"
                  >
                    <option value="">Uncategorized</option>
                    {categories.map((c) => (
                      <option key={c.id} value={c.id}>
                        {c.name}
                      </option>
                    ))}
                  </select>
                </div>
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">Product Title</label>
                <input
                  required
                  placeholder="Thunderbolt 4 Workstation Dock"
                  value={newProduct.title}
                  onChange={(e) => setNewProduct({ ...newProduct, title: e.target.value })}
                  className="w-full p-2 text-xs bg-slate-50 border border-slate-200 rounded-lg"
                />
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">Description</label>
                <textarea
                  rows={2}
                  value={newProduct.description}
                  onChange={(e) => setNewProduct({ ...newProduct, description: e.target.value })}
                  className="w-full p-2 text-xs bg-slate-50 border border-slate-200 rounded-lg"
                />
              </div>
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block text-xs font-semibold text-slate-700 mb-1">Unit Price (USD)</label>
                  <input
                    type="number"
                    step="0.01"
                    min="0.01"
                    required
                    value={newProduct.price}
                    onChange={(e) => setNewProduct({ ...newProduct, price: parseFloat(e.target.value) || 0 })}
                    className="w-full p-2 text-xs bg-slate-50 border border-slate-200 rounded-lg"
                  />
                </div>
                <div>
                  <label className="block text-xs font-semibold text-slate-700 mb-1">Initial Stock</label>
                  <input
                    type="number"
                    min="0"
                    required
                    value={newProduct.initialStock}
                    onChange={(e) => setNewProduct({ ...newProduct, initialStock: parseInt(e.target.value) || 0 })}
                    className="w-full p-2 text-xs bg-slate-50 border border-slate-200 rounded-lg"
                  />
                </div>
              </div>
              <div className="flex justify-end gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => setIsProductModalOpen(false)}
                  className="px-3 py-1.5 text-xs font-semibold text-slate-600 hover:bg-slate-100 rounded-lg"
                >
                  Cancel
                </button>
                <button
                  type="submit"
                  disabled={createProductMutation.isPending}
                  className="px-4 py-1.5 text-xs font-semibold bg-emerald-600 hover:bg-emerald-700 text-white rounded-lg"
                >
                  {createProductMutation.isPending ? 'Saving...' : 'Publish SKU'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
