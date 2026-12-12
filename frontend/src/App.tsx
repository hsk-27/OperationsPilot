import React, { lazy, Suspense } from 'react';
import { BrowserRouter, Routes, Route, Navigate } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider, useAuth } from './context/AuthContext';
import { AppLayout } from './components/layout/AppLayout';
import { Login } from './pages/Login';
import { Register } from './pages/Register';

const Dashboard = lazy(() => import('./pages/Dashboard').then((module) => ({ default: module.Dashboard })));
const Invoices = lazy(() => import('./pages/Invoices').then((module) => ({ default: module.Invoices })));
const InvoiceDetailPage = lazy(() => import('./pages/InvoiceDetail').then((module) => ({ default: module.InvoiceDetailPage })));
const Approvals = lazy(() => import('./pages/Approvals').then((module) => ({ default: module.Approvals })));
const Suppliers = lazy(() => import('./pages/Suppliers').then((module) => ({ default: module.Suppliers })));
const PurchaseOrders = lazy(() => import('./pages/PurchaseOrders').then((module) => ({ default: module.PurchaseOrders })));
const WorkflowBuilder = lazy(() => import('./pages/WorkflowBuilder').then((module) => ({ default: module.WorkflowBuilder })));
const Executions = lazy(() => import('./pages/Executions').then((module) => ({ default: module.Executions })));
const Analytics = lazy(() => import('./pages/Analytics').then((module) => ({ default: module.Analytics })));
const Audit = lazy(() => import('./pages/Audit').then((module) => ({ default: module.Audit })));
const Settings = lazy(() => import('./pages/Settings').then((module) => ({ default: module.Settings })));
const Storefront = lazy(() => import('./pages/Storefront').then((module) => ({ default: module.Storefront })));
const Orders = lazy(() => import('./pages/Orders').then((module) => ({ default: module.Orders })));
const Inventory = lazy(() => import('./pages/Inventory').then((module) => ({ default: module.Inventory })));
const Assistant = lazy(() => import('./pages/Assistant').then((module) => ({ default: module.Assistant })));

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 5000,
      retry: 1,
    },
  },
});

const ProtectedRoute: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const { isAuthenticated, isLoading } = useAuth();

  if (isLoading) {
    return (
      <div className="min-h-screen flex items-center justify-center bg-slate-900 text-white text-sm">
        <div className="flex items-center gap-2">
          <div className="w-4 h-4 border-2 border-indigo-400 border-t-transparent rounded-full animate-spin"></div>
          <span>Authenticating OperationsPilot Session...</span>
        </div>
      </div>
    );
  }

  if (!isAuthenticated) {
    return <Navigate to="/login" replace />;
  }

  return <>{children}</>;
};

export const App: React.FC = () => {
  return (
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <BrowserRouter>
          <Suspense fallback={<div className="min-h-screen flex items-center justify-center text-sm text-slate-500">Loading page…</div>}>
            <Routes>
              {/* Public Auth Routes */}
              <Route path="/login" element={<Login />} />
              <Route path="/register" element={<Register />} />

              {/* Protected Enterprise Routes */}
              <Route
                path="/"
                element={
                  <ProtectedRoute>
                    <AppLayout />
                  </ProtectedRoute>
                }
              >
                <Route index element={<Navigate to="/dashboard" replace />} />
                <Route path="dashboard" element={<Dashboard />} />
                <Route path="invoices" element={<Invoices />} />
                <Route path="invoices/:id" element={<InvoiceDetailPage />} />
                <Route path="approvals" element={<Approvals />} />
                <Route path="purchase-orders" element={<PurchaseOrders />} />
                <Route path="suppliers" element={<Suppliers />} />
                <Route path="workflows" element={<WorkflowBuilder />} />
                <Route path="executions" element={<Executions />} />
                <Route path="analytics" element={<Analytics />} />
                <Route path="audit" element={<Audit />} />
                <Route path="settings" element={<Settings />} />
                <Route path="storefront" element={<Storefront />} />
                <Route path="orders" element={<Orders />} />
                <Route path="inventory" element={<Inventory />} />
                <Route path="assistant" element={<Assistant />} />
              </Route>

              {/* Catch-all */}
              <Route path="*" element={<Navigate to="/dashboard" replace />} />
            </Routes>
          </Suspense>
        </BrowserRouter>
      </AuthProvider>
    </QueryClientProvider>
  );
};

export default App;
