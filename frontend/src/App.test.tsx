import { describe, it, expect, vi, afterEach } from 'vitest';
import { render, screen, fireEvent, cleanup } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider } from './context/AuthContext';
import { Login } from './pages/Login';
import { Assistant } from './pages/Assistant';

vi.mock('./api/client', () => ({
  default: {
    get: vi.fn().mockResolvedValue({ data: [] }),
    post: vi.fn().mockResolvedValue({ data: {} }),
    put: vi.fn().mockResolvedValue({ data: {} }),
    delete: vi.fn().mockResolvedValue({ data: {} }),
  },
}));

afterEach(() => {
  cleanup();
});

const renderWithProviders = (ui: React.ReactElement) => {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <AuthProvider>
        <MemoryRouter>{ui}</MemoryRouter>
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

  it('renders Sidekick Operations Assistant with starter prompts', () => {
    renderWithProviders(<Assistant />);
    expect(screen.getByText(/Sidekick Operations Assistant/i)).toBeTruthy();
    expect(screen.getByText(/Which items are currently low on stock\?/i)).toBeTruthy();
  });
});
