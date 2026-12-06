import React from 'react';
import { useQuery } from '@tanstack/react-query';
import api from '../api/client';
import { OverviewAnalytics, ApiResponse } from '../types';
import {
  Clock,
  DollarSign,
  Zap,
  ShieldCheck,
  Activity,
} from 'lucide-react';

export const Analytics: React.FC = () => {
  const { data: analytics, isLoading } = useQuery<OverviewAnalytics>({
    queryKey: ['analytics-overview'],
    queryFn: async () => {
      const res = await api.get<ApiResponse<OverviewAnalytics>>('/analytics/overview');
      return res.data.data;
    },
  });

  const { data: invoiceBreakdown } = useQuery<Record<string, number>>({
    queryKey: ['analytics-invoices'],
    queryFn: async () => {
      const res = await api.get<ApiResponse<Record<string, number>>>('/analytics/invoices');
      return res.data.data;
    },
  });

  const { data: workflowStats } = useQuery<Record<string, any>>({
    queryKey: ['analytics-workflows'],
    queryFn: async () => {
      const res = await api.get<ApiResponse<Record<string, any>>>('/analytics/workflows');
      return res.data.data;
    },
  });

  const { data: aiStats } = useQuery<Record<string, any>>({
    queryKey: ['analytics-ai-usage'],
    queryFn: async () => {
      const res = await api.get<ApiResponse<Record<string, any>>>('/analytics/ai-usage');
      return res.data.data;
    },
  });

  const { data: approvalStats } = useQuery<Record<string, any>>({
    queryKey: ['analytics-approvals'],
    queryFn: async () => {
      const res = await api.get<ApiResponse<Record<string, any>>>('/analytics/approvals');
      return res.data.data;
    },
  });

  return (
    <div className="space-y-6">
      {/* Header */}
      <div>
        <h2 className="text-xl font-bold text-slate-900 tracking-tight">Operational Intelligence &amp; Processing Telemetry</h2>
        <p className="text-xs text-slate-500">
          Live accounts payable metrics, workflow cycle durations, approval turnaround, and persisted AI telemetry
        </p>
      </div>

      {/* Top Telemetry Grid */}
      <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-4">
        <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
          <div className="flex items-center justify-between">
            <span className="text-xs font-semibold text-slate-500 uppercase tracking-wider">Avg Settlement Cycle</span>
            <Clock className="w-4 h-4 text-emerald-700" />
          </div>
          <p className="text-2xl font-bold text-slate-900 mt-2 font-mono">
            {isLoading ? '...' : `${Number(analytics?.avgProcessingTimeSec ?? 0).toFixed(1)}s`}
          </p>
          <p className="text-xs text-slate-400 mt-1">Measured from completed workflow runs</p>
        </div>

        <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
          <div className="flex items-center justify-between">
            <span className="text-xs font-semibold text-slate-500 uppercase tracking-wider">Avg Extraction Latency</span>
            <Zap className="w-4 h-4 text-amber-500" />
          </div>
          <p className="text-2xl font-bold text-slate-900 mt-2 font-mono">
            {isLoading ? '...' : `${Number(analytics?.avgAiLatencyMs ?? 0)} ms`}
          </p>
          <p className="text-xs text-slate-500 mt-1">
            Provider: <span className="font-semibold text-slate-700">{aiStats?.provider || 'Active Provider'}</span>
          </p>
        </div>

        <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
          <div className="flex items-center justify-between">
            <span className="text-xs font-semibold text-slate-500 uppercase tracking-wider">Est. AI Compute Cost</span>
            <DollarSign className="w-4 h-4 text-emerald-600" />
          </div>
          <p className="text-2xl font-bold text-slate-900 mt-2 font-mono">
            ${isLoading ? '...' : Number(analytics?.estimatedAiCost ?? 0).toFixed(4)}
          </p>
          <p className="text-xs text-slate-400 mt-1">
            {Number(aiStats?.totalTokens ?? analytics?.totalAiTokens ?? 0).toLocaleString()} tokens across {Number(aiStats?.totalInvocations ?? 0)} calls
          </p>
        </div>

        <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm">
          <div className="flex items-center justify-between">
            <span className="text-xs font-semibold text-slate-500 uppercase tracking-wider">Workflow Success Rate</span>
            <ShieldCheck className="w-4 h-4 text-emerald-700" />
          </div>
          <p className="text-2xl font-bold text-emerald-700 mt-2 font-mono">
            {isLoading ? '...' : `${Number(workflowStats?.successRatePercent ?? analytics?.workflowSuccessRate ?? 0).toFixed(1)}%`}
          </p>
          <p className="text-xs text-slate-400 mt-1">
            {Number(workflowStats?.completedExecutions ?? 0)} / {Number(workflowStats?.totalExecutions ?? 0)} executions completed
          </p>
        </div>
      </div>

      {/* Persisted Breakdown Card */}
      <div className="bg-white rounded-xl border border-slate-200 shadow-sm p-6 space-y-4">
        <div className="flex items-center justify-between pb-3 border-b border-slate-100">
          <div className="flex items-center gap-2.5">
            <Activity className="w-5 h-5 text-emerald-700" />
            <div>
              <h3 className="font-bold text-sm text-slate-900">Live Workflow, Approval &amp; Invoice Breakdown</h3>
              <p className="text-xs text-slate-500">Aggregated directly from persisted tenant executions, decisions, and invoices</p>
            </div>
          </div>
          <span className="px-3 py-1 bg-slate-100 text-slate-700 rounded-full font-semibold text-xs border border-slate-200">
            Total Invoices: {analytics?.totalInvoices ?? 0}
          </span>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-3 gap-4 pt-2">
          <div className="p-4 bg-slate-50 rounded-xl border border-slate-200">
            <span className="text-xs font-bold text-slate-700">Approval Turnaround</span>
            <p className="text-2xl font-extrabold text-slate-900 mt-1 font-mono">
              {Number(approvalStats?.averageDecisionTimeHours ?? 0).toFixed(1)}h avg
            </p>
            <p className="text-[11px] text-slate-500 mt-1">
              Pending: {approvalStats?.pendingTasks ?? 0} • Decided: {approvalStats?.decidedTasks ?? 0} • Cancelled: {approvalStats?.cancelledTasks ?? 0}
            </p>
          </div>

          <div className="p-4 bg-slate-50 rounded-xl border border-slate-200">
            <span className="text-xs font-bold text-slate-700">Execution Queue Health</span>
            <p className="text-2xl font-extrabold text-slate-900 mt-1 font-mono">
              {Number(workflowStats?.averageCycleTimeSec ?? 0).toFixed(1)}s avg
            </p>
            <p className="text-[11px] text-slate-500 mt-1">
              Waiting: {workflowStats?.waitingApprovalExecutions ?? 0} • Failed: {workflowStats?.failedExecutions ?? 0} • Running: {workflowStats?.runningExecutions ?? 0}
            </p>
          </div>

          <div className="p-4 bg-slate-50 rounded-xl border border-slate-200">
            <span className="text-xs font-bold text-slate-700">Invoice Pipeline States</span>
            <p className="text-2xl font-extrabold text-slate-900 mt-1 font-mono">
              {invoiceBreakdown?.EXPORTED ?? 0} exported
            </p>
            <p className="text-[11px] text-slate-500 mt-1">
              Review: {invoiceBreakdown?.NEEDS_REVIEW ?? 0} • Pending Approval: {invoiceBreakdown?.PENDING_APPROVAL ?? 0} • Approved: {invoiceBreakdown?.APPROVED ?? 0}
            </p>
          </div>
        </div>
      </div>
    </div>
  );
};
