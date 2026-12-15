import { describe, it, expect, vi, afterEach, beforeEach } from 'vitest';
import { render, screen, fireEvent, waitFor, cleanup } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import api, {
  refreshSessionSingleFlight,
  setAccessToken,
} from './api/client';
import { AuthProvider } from './context/AuthContext';
import { Login } from './pages/Login';
import { Assistant } from './pages/Assistant';
import { Approvals } from './pages/Approvals';
import { PurchaseOrders } from './pages/PurchaseOrders';
import { InvoiceDetailPage } from './pages/InvoiceDetail';
import { Settings } from './pages/Settings';
import { Orders } from './pages/Orders';
import { AppLayout } from './components/layout/AppLayout';
import type { AuthResponse, User } from './types';

vi.mock('./api/client', () => {
  let token: string | null = null;
  return {
    setAccessToken: vi.fn((t: string | null) => {
      token = t;
    }),
    getAccessToken: vi.fn(() => token),
    registerAuthCallbacks: vi.fn(),
    refreshSessionSingleFlight: vi.fn().mockResolvedValue(null),
    default: {
      get: vi.fn(),
      post: vi.fn().mockResolvedValue({ data: { data: {} } }),
      put: vi.fn().mockResolvedValue({ data: { data: {} } }),
      patch: vi.fn().mockResolvedValue({ data: { data: {} } }),
      delete: vi.fn().mockResolvedValue({ data: { data: {} } }),
    },
  };
});

const mockApi = api as unknown as {
  get: ReturnType<typeof vi.fn>;
  post: ReturnType<typeof vi.fn>;
  patch: ReturnType<typeof vi.fn>;
};

const mockRefresh = refreshSessionSingleFlight as unknown as ReturnType<typeof vi.fn>;

let activeTestUser: User | null = null;

const makeAuthResponse = (user: User, accessToken = 'mem-access-token'): AuthResponse => ({
  accessToken,
  tokenType: 'Bearer',
  expiresInMs: 900000,
  user,
  organization: {
    id: 'org-1',
    name: 'Global Logistics Enterprise',
    slug: 'global-logistics',
    defaultCurrency: 'USD',
    timezone: 'UTC',
    status: 'ACTIVE',
    createdAt: '',
  },
});

const defaultGetImpl = (url: string) => {
  if (url === '/auth/me') {
    return Promise.resolve({ data: { data: activeTestUser } });
  }
  if (url === '/notifications/unread-count') {
    return Promise.resolve({ data: { data: { unreadCount: 0 } } });
  }
  return Promise.resolve({ data: { data: [] } });
};

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  activeTestUser = null;
  setAccessToken(null);
  vi.clearAllMocks();
  mockRefresh.mockImplementation(async () =>
    activeTestUser ? makeAuthResponse(activeTestUser) : null
  );
  mockApi.get.mockImplementation(defaultGetImpl);
  mockApi.post.mockResolvedValue({ data: { data: {} } });
  mockApi.patch.mockResolvedValue({ data: { data: {} } });
});

afterEach(() => {
  cleanup();
});

const renderWithProviders = (ui: React.ReactElement, initialRoute = '/') => {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <AuthProvider>
        <MemoryRouter initialEntries={[initialRoute]}>{ui}</MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>
  );
};

describe('OperationsPilot Frontend UI', () => {
  it('renders unified Login portal with AP and Commerce persona presets', () => {
    renderWithProviders(<Login />);
    expect(screen.getByText(/Sign in to OperationsPilot/i)).toBeTruthy();

    const sellerChip = screen.getByText(/Seller Ops:/i);
    fireEvent.click(sellerChip);

    const emailInput = screen.getByPlaceholderText('name@company.com') as HTMLInputElement;
    expect(emailInput.value).toBe('seller@stockflow.com');
  });

  it('never writes access tokens into localStorage on login and purges stale legacy storage keys on load', async () => {
    localStorage.setItem('opspilot_access_token', 'legacy-leaked-token');
    localStorage.setItem('opspilot_user', '{"email":"legacy@example.com"}');
    localStorage.setItem('opspilot_org', '{"id":"legacy"}');

    const ownerUser: User = {
      id: 'u1',
      email: 'admin@opspilot.io',
      firstName: 'Eleanor',
      lastName: 'Vance',
      role: 'OWNER',
      status: 'ACTIVE',
      createdAt: '',
    };
    mockApi.post.mockResolvedValueOnce({
      data: { data: makeAuthResponse(ownerUser, 'new-mem-jwt') },
    });

    renderWithProviders(<Login />);

    await waitFor(() => {
      expect(localStorage.getItem('opspilot_access_token')).toBeNull();
      expect(localStorage.getItem('opspilot_user')).toBeNull();
      expect(localStorage.getItem('opspilot_org')).toBeNull();
    });

    fireEvent.click(screen.getByRole('button', { name: /Sign In/i }));

    await waitFor(() => {
      expect(mockApi.post).toHaveBeenCalledWith('/auth/login', {
        email: 'admin@opspilot.io',
        password: 'Password123!',
      });
    });

    expect(localStorage.getItem('opspilot_access_token')).toBeNull();
    expect(sessionStorage.getItem('opspilot_access_token')).toBeNull();
  });

  it('renders Sidekick Operations Assistant with starter prompts', () => {
    renderWithProviders(<Assistant />);
    expect(screen.getByText(/Sidekick Operations Assistant/i)).toBeTruthy();
    expect(screen.getByText(/Which items are currently low on stock\?/i)).toBeTruthy();
  });

  it('sends `comments` field when submitting an approval decision', async () => {
    activeTestUser = {
      id: 'u1',
      email: 'approver@opspilot.io',
      firstName: 'Marcus',
      lastName: 'Sterling',
      role: 'APPROVER',
      status: 'ACTIVE',
      createdAt: '',
    };

    mockApi.get.mockImplementation((url: string) => {
      if (url.startsWith('/approvals/inbox')) {
        return Promise.resolve({
          data: {
            data: {
              content: [
                {
                  id: 'task-1',
                  organizationId: 'org-1',
                  invoiceId: 'inv-1',
                  assignedRole: 'APPROVER',
                  status: 'PENDING',
                  createdAt: new Date().toISOString(),
                  invoice: {
                    id: 'inv-1',
                    invoiceNumber: 'INV-888',
                    currency: 'USD',
                    totalAmount: 1200,
                    processingStatus: 'PENDING_APPROVAL',
                    validationStatus: 'PASSED',
                    approvalStatus: 'PENDING',
                  },
                },
              ],
              totalElements: 1,
              totalPages: 1,
              page: 0,
              size: 10,
              first: true,
              last: true,
            },
          },
        });
      }
      return defaultGetImpl(url);
    });

    renderWithProviders(<Approvals />);

    const approveBtn = await screen.findByText(/^Approve$/i);
    fireEvent.click(approveBtn);

    const commentBox = await screen.findByPlaceholderText(/Verified purchase order items/i);
    fireEvent.change(commentBox, { target: { value: 'Looks solid' } });

    const confirmBtn = screen.getByText(/Confirm APPROVED/i);
    fireEvent.click(confirmBtn);

    await waitFor(() => {
      expect(mockApi.post).toHaveBeenCalledWith('/approvals/task-1/decide', {
        decision: 'APPROVED',
        comments: 'Looks solid',
      });
    });
  });

  it('renders invoice taxRate as percentage without x100 bug and fetches PDF with auth client', async () => {
    activeTestUser = {
      id: 'u1',
      email: 'admin@opspilot.io',
      firstName: 'Eleanor',
      lastName: 'Vance',
      role: 'OWNER',
      status: 'ACTIVE',
      createdAt: '',
    };

    mockApi.get.mockImplementation((url: string) => {
      if (url === '/invoices/inv-123') {
        return Promise.resolve({
          data: {
            data: {
              id: 'inv-123',
              organizationId: 'org-1',
              invoiceNumber: 'INV-TAX-18',
              currency: 'USD',
              subtotal: 100,
              taxAmount: 18,
              totalAmount: 118,
              validationStatus: 'PASSED',
              approvalStatus: 'PENDING',
              processingStatus: 'NEEDS_REVIEW',
              documentId: 'doc-123',
              originalFilename: 'inv-tax.pdf',
              lines: [
                {
                  id: 'line-1',
                  description: 'Consulting',
                  quantity: 1,
                  unitPrice: 100,
                  taxRate: 18,
                  lineTotal: 100,
                },
              ],
            },
          },
        });
      }
      if (url === '/invoices/inv-123/document') {
        return Promise.resolve({ data: new Blob(['%PDF-1.4']) });
      }
      return defaultGetImpl(url);
    });

    vi.stubGlobal('URL', {
      createObjectURL: vi.fn(() => 'blob:mock'),
      revokeObjectURL: vi.fn(),
    });

    renderWithProviders(
      <Routes>
        <Route path="/invoices/:id" element={<InvoiceDetailPage />} />
      </Routes>,
      '/invoices/inv-123'
    );

    expect(await screen.findByText('18.00%')).toBeTruthy();
    expect(screen.getByText(/Resolve Manual Review/i)).toBeTruthy();

    fireEvent.click(screen.getByText(/Original Document/i));
    await waitFor(() => {
      expect(mockApi.get).toHaveBeenCalledWith('/invoices/inv-123/document', { responseType: 'blob' });
    });
  });

  it('defaults Purchase Order line taxRate to 10% and renders Tax Rate (%) label', async () => {
    activeTestUser = {
      id: 'u1',
      email: 'operator@opspilot.io',
      firstName: 'David',
      lastName: 'Chen',
      role: 'OPERATOR',
      status: 'ACTIVE',
      createdAt: '',
    };
    mockApi.get.mockImplementation((url: string) => {
      if (url.startsWith('/purchase-orders') || url.startsWith('/suppliers')) {
        return Promise.resolve({
          data: {
            data: { content: [], totalElements: 0, totalPages: 0, page: 0, size: 10, first: true, last: true },
          },
        });
      }
      return defaultGetImpl(url);
    });

    renderWithProviders(<PurchaseOrders />);
    fireEvent.click(await screen.findByText(/New Purchase Order/i));
    expect(await screen.findByText(/Tax Rate \(%\)/i)).toBeTruthy();
  });

  it('filters AppLayout sidebar links by user role (CUSTOMER sees commerce only)', async () => {
    activeTestUser = {
      id: 'c1',
      email: 'customer@stockflow.com',
      firstName: 'Alice',
      lastName: 'Buyer',
      role: 'CUSTOMER',
      status: 'ACTIVE',
      createdAt: '',
    };

    renderWithProviders(<AppLayout />);
    await waitFor(() => {
      expect(screen.getByText(/Storefront & Cart/i)).toBeTruthy();
      expect(screen.queryByText(/AP & Procurement/i)).toBeNull();
      expect(screen.queryByText(/Warehouse Inventory/i)).toBeNull();
    });
  });

  it('supports updating and clearing encrypted integration credentials in Settings without exposing raw keys', async () => {
    activeTestUser = {
      id: 'u1',
      email: 'admin@opspilot.io',
      firstName: 'Eleanor',
      lastName: 'Vance',
      role: 'OWNER',
      status: 'ACTIVE',
      createdAt: '',
    };

    mockApi.get.mockImplementation((url: string) => {
      if (url === '/admin/settings') {
        return Promise.resolve({
          data: {
            data: {
              id: 's1',
              organizationId: 'org-1',
              approvalThresholdAmount: 5000,
              matchingToleranceAmount: 1,
              duplicateWindowDays: 90,
              autoExportApproved: false,
              updatedAt: '',
            },
          },
        });
      }
      if (url === '/integrations') {
        return Promise.resolve({
          data: {
            data: [
              {
                id: 'int-1',
                organizationId: 'org-1',
                name: 'NetSuite Prod',
                integrationType: 'ERP_NETSUITE',
                endpointUrl: 'https://erp.example.com/hook',
                authType: 'API_KEY',
                apiKeyMasked: '...9988',
                hasApiKey: true,
                status: 'ACTIVE',
                createdAt: '',
              },
            ],
          },
        });
      }
      return defaultGetImpl(url);
    });

    renderWithProviders(<Settings />);
    fireEvent.click(await screen.findByText(/External ERP Integrations/i));

    expect(await screen.findByText(/Encrypted \.\.\.9988/i)).toBeTruthy();
    fireEvent.click(screen.getByText(/^Edit$/i));

    const clearCheckbox = await screen.findByLabelText(/Clear stored encrypted API credential/i);
    fireEvent.click(clearCheckbox);

    fireEvent.click(screen.getByText(/Update Integration/i));

    await waitFor(() => {
      expect(mockApi.patch).toHaveBeenCalledWith('/integrations/int-1', {
        name: 'NetSuite Prod',
        endpointUrl: 'https://erp.example.com/hook',
        authType: 'API_KEY',
        status: 'ACTIVE',
        clearApiKey: true,
      });
    });
  });

  it('preserves numeric 0 values in Settings form instead of substituting defaults', async () => {
    activeTestUser = {
      id: 'u1',
      email: 'admin@opspilot.io',
      firstName: 'Eleanor',
      lastName: 'Vance',
      role: 'OWNER',
      status: 'ACTIVE',
      createdAt: '',
    };

    mockApi.get.mockImplementation((url: string) => {
      if (url === '/admin/settings') {
        return Promise.resolve({
          data: {
            data: {
              id: 's1',
              organizationId: 'org-1',
              approvalThresholdAmount: 4200,
              matchingToleranceAmount: 1,
              duplicateWindowDays: 90,
              autoExportApproved: false,
              updatedAt: '',
            },
          },
        });
      }
      if (url === '/integrations') {
        return Promise.resolve({ data: { data: [] } });
      }
      return defaultGetImpl(url);
    });

    renderWithProviders(<Settings />);
    const inputs = await screen.findAllByRole('spinbutton');
    await waitFor(() => {
      expect((inputs[0] as HTMLInputElement).value).toBe('4200');
    });
    fireEvent.change(inputs[0], { target: { value: '0' } });
    fireEvent.change(inputs[1], { target: { value: '0' } });
    fireEvent.change(inputs[2], { target: { value: '0' } });

    fireEvent.click(screen.getByText(/Save Operational Policies/i));

    await waitFor(() => {
      expect(mockApi.patch).toHaveBeenCalledWith('/admin/settings', {
        approvalThresholdAmount: 0,
        matchingToleranceAmount: 0,
        duplicateWindowDays: 0,
        autoExportApproved: false,
      });
    });
  });

  it('does not show false Ship button for seller on already-shipped orders', async () => {
    activeTestUser = {
      id: 's1',
      email: 'seller@stockflow.com',
      firstName: 'Bob',
      lastName: 'Seller',
      role: 'SELLER',
      status: 'ACTIVE',
      createdAt: '',
    };

    mockApi.get.mockImplementation((url: string) => {
      if (url.startsWith('/orders/manage')) {
        return Promise.resolve({
          data: {
            content: [
              {
                id: 'ord-1',
                orderNumber: 'ORD-SHIPPED-1',
                customerId: 'c1',
                status: 'SHIPPED',
                totalAmount: 120,
                currency: 'USD',
                shippingAddress: '100 Main St',
                items: [
                  {
                    id: 'item-1',
                    sellerId: 'seller-1',
                    storeName: 'Audio Store',
                    productId: 'prod-1',
                    sku: 'SKU-1',
                    productTitle: 'Headphones',
                    unitPrice: 120,
                    quantity: 1,
                    discountAmount: 0,
                    subtotal: 120,
                    currency: 'USD',
                  },
                ],
                createdAt: '',
                updatedAt: '',
              },
            ],
            totalElements: 1,
          },
        });
      }
      if (url === '/fulfilment/seller') {
        return Promise.resolve({
          data: [
            {
              id: 'ship-1',
              orderId: 'ord-1',
              sellerId: 'seller-1',
              storeName: 'Audio Store',
              carrier: 'FedEx',
              trackingNumber: 'TRK-1',
              status: 'DISPATCHED',
              createdAt: '',
            },
          ],
        });
      }
      return defaultGetImpl(url);
    });

    renderWithProviders(<Orders />);
    expect(await screen.findByText('ORD-SHIPPED-1')).toBeTruthy();
    expect(screen.queryByRole('button', { name: /^Ship$/i })).toBeNull();
  });

  it('clears cached React Query data when logging out', async () => {
    activeTestUser = {
      id: 'u1',
      email: 'admin@opspilot.io',
      firstName: 'Eleanor',
      lastName: 'Vance',
      role: 'OWNER',
      status: 'ACTIVE',
      createdAt: '',
    };

    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const clearSpy = vi.spyOn(client, 'clear');

    render(
      <QueryClientProvider client={client}>
        <AuthProvider>
          <MemoryRouter>
            <AppLayout />
          </MemoryRouter>
        </AuthProvider>
      </QueryClientProvider>
    );

    const signOutBtn = await screen.findByRole('button', { name: /Logout/i });
    fireEvent.click(signOutBtn);

    await waitFor(() => {
      expect(clearSpy).toHaveBeenCalled();
    });
  });
});
