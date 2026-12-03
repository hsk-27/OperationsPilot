import React, { useState } from 'react';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import api from '../api/client';
import { ChatConversation, ChatMessage } from '../types';
import {
  Bot,
  Send,
  Sparkles,
  Trash2,
  MessageSquare,
} from 'lucide-react';

export const Assistant: React.FC = () => {
  const queryClient = useQueryClient();
  const navigate = useNavigate();

  const [sessionId] = useState<string>(() => {
    const existing = localStorage.getItem('operationspilot_chat_session');
    if (existing) return existing;
    const generated = `sess-${Date.now()}`;
    localStorage.setItem('operationspilot_chat_session', generated);
    return generated;
  });

  const [activeConversationId, setActiveConversationId] = useState<string | null>(null);
  const [input, setInput] = useState('');

  const { data: conversations = [] } = useQuery<ChatConversation[]>({
    queryKey: ['chat-conversations', sessionId],
    queryFn: async () => {
      const res = await api.get<ChatConversation[]>(`/chat/conversations?sessionId=${encodeURIComponent(sessionId)}`);
      return res.data;
    },
  });

  const activeConversation = conversations.find((c) => c.id === activeConversationId) ?? conversations[0] ?? null;

  const sendMutation = useMutation({
    mutationFn: async (text: string) => {
      const res = await api.post<ChatMessage>('/chat/message', {
        message: text,
        sessionId,
        conversationId: activeConversation?.id ?? null,
      });
      return res.data;
    },
    onSuccess: (msg) => {
      setActiveConversationId(msg.conversationId);
      setInput('');
      queryClient.invalidateQueries({ queryKey: ['chat-conversations'] });
    },
  });

  const deleteConversationMutation = useMutation({
    mutationFn: async (id: string) => {
      await api.delete(`/chat/conversations/${id}?sessionId=${encodeURIComponent(sessionId)}`);
    },
    onSuccess: () => {
      setActiveConversationId(null);
      queryClient.invalidateQueries({ queryKey: ['chat-conversations'] });
    },
  });

  const starterPrompts = [
    'Show me active categories and catalog products',
    'Which items are currently low on stock?',
    'Summarize platform order metrics and outbox health',
    'Explain how returns and restock refunds work',
  ];

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!input.trim() || sendMutation.isPending) return;
    sendMutation.mutate(input.trim());
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 tracking-tight">Sidekick Operations Assistant</h2>
          <p className="text-xs text-slate-500">
            Role-aware conversational assistant backed by live catalog, inventory, order, and operations telemetry
          </p>
        </div>
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-4 gap-6 items-start">
        {/* Conversations History */}
        <div className="bg-white rounded-xl border border-slate-200 shadow-sm p-4 space-y-3">
          <div className="flex items-center justify-between pb-2 border-b border-slate-100">
            <span className="text-xs font-bold text-slate-800 uppercase tracking-wider">Threads</span>
            <button
              onClick={() => setActiveConversationId(null)}
              className="text-[11px] font-semibold text-emerald-700 hover:underline"
            >
              + New Chat
            </button>
          </div>
          {conversations.length > 0 ? (
            <div className="space-y-1.5 max-h-96 overflow-y-auto">
              {conversations.map((conv) => (
                <div
                  key={conv.id}
                  onClick={() => setActiveConversationId(conv.id)}
                  className={`p-2.5 rounded-lg border text-xs cursor-pointer flex items-center justify-between gap-2 transition-colors ${
                    activeConversation?.id === conv.id
                      ? 'bg-emerald-50 border-emerald-200 text-emerald-900'
                      : 'bg-slate-50 border-slate-200 text-slate-700 hover:bg-slate-100'
                  }`}
                >
                  <div className="flex items-center gap-2 min-w-0">
                    <MessageSquare className="w-3.5 h-3.5 flex-shrink-0" />
                    <span className="truncate font-medium">{conv.title || 'Operations Chat'}</span>
                  </div>
                  <button
                    onClick={(e) => {
                      e.stopPropagation();
                      deleteConversationMutation.mutate(conv.id);
                    }}
                    className="text-slate-400 hover:text-rose-600"
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                  </button>
                </div>
              ))}
            </div>
          ) : (
            <p className="text-xs text-slate-400 py-4 text-center">No active threads yet.</p>
          )}
        </div>

        {/* Main Chat Thread */}
        <div className="lg:col-span-3 bg-white rounded-xl border border-slate-200 shadow-sm flex flex-col h-[560px]">
          <div className="p-4 border-b border-slate-100 flex items-center justify-between bg-slate-50/70 rounded-t-xl">
            <div className="flex items-center gap-2.5">
              <div className="w-8 h-8 rounded-lg bg-slate-900 text-emerald-400 flex items-center justify-center">
                <Bot className="w-4 h-4" />
              </div>
              <div>
                <h3 className="text-sm font-bold text-slate-900">OperationsPilot Sidekick</h3>
                <p className="text-[11px] text-slate-500">Persona-scoped responses via /api/v1/chat/message</p>
              </div>
            </div>
          </div>

          <div className="flex-1 overflow-y-auto p-5 space-y-4">
            {activeConversation && activeConversation.messages.length > 0 ? (
              activeConversation.messages.map((msg) => (
                <div
                  key={msg.id}
                  className={`flex ${msg.sender === 'USER' ? 'justify-end' : 'justify-start'}`}
                >
                  <div
                    className={`max-w-[82%] rounded-xl px-4 py-3 text-xs leading-relaxed ${
                      msg.sender === 'USER'
                        ? 'bg-slate-900 text-white'
                        : 'bg-slate-100 text-slate-800 border border-slate-200'
                    }`}
                  >
                    <p className="whitespace-pre-wrap">{msg.content}</p>
                    {msg.suggestedActions && msg.suggestedActions.length > 0 && (
                      <div className="flex flex-wrap gap-1.5 mt-3 pt-2 border-t border-slate-200/70">
                        {msg.suggestedActions.map((act, idx) => (
                          <button
                            key={idx}
                            onClick={() => {
                              if (act.actionType === 'NAVIGATE' && act.payload.startsWith('/')) {
                                navigate(act.payload);
                              } else {
                                sendMutation.mutate(act.payload || act.label);
                              }
                            }}
                            className="px-2.5 py-1 bg-white hover:bg-emerald-50 text-emerald-700 border border-emerald-200 rounded-md text-[11px] font-semibold transition-colors"
                          >
                            {act.label}
                          </button>
                        ))}
                      </div>
                    )}
                  </div>
                </div>
              ))
            ) : (
              <div className="h-full flex flex-col items-center justify-center text-center space-y-4">
                <div className="w-12 h-12 rounded-2xl bg-emerald-50 text-emerald-600 flex items-center justify-center border border-emerald-200">
                  <Sparkles className="w-6 h-6" />
                </div>
                <div className="max-w-md space-y-1">
                  <h4 className="text-sm font-bold text-slate-900">Ask Sidekick anything across Commerce &amp; Inventory</h4>
                  <p className="text-xs text-slate-500">
                    Choose a starter prompt or type your own query below to inspect products, stock alerts, or order status.
                  </p>
                </div>
                <div className="flex flex-wrap justify-center gap-2 max-w-lg">
                  {starterPrompts.map((prompt) => (
                    <button
                      key={prompt}
                      onClick={() => sendMutation.mutate(prompt)}
                      className="px-3 py-1.5 bg-slate-50 hover:bg-emerald-50 text-slate-700 hover:text-emerald-800 border border-slate-200 rounded-lg text-xs font-medium transition-colors"
                    >
                      {prompt}
                    </button>
                  ))}
                </div>
              </div>
            )}
          </div>

          <form onSubmit={handleSubmit} className="p-4 border-t border-slate-100 flex items-center gap-2">
            <input
              type="text"
              placeholder="Ask Sidekick about products, stock levels, orders, or returns..."
              value={input}
              onChange={(e) => setInput(e.target.value)}
              className="flex-1 px-3.5 py-2.5 text-xs bg-slate-50 border border-slate-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-emerald-600"
            />
            <button
              type="submit"
              disabled={!input.trim() || sendMutation.isPending}
              className="inline-flex items-center gap-1.5 px-4 py-2.5 bg-emerald-600 hover:bg-emerald-700 disabled:opacity-40 text-white rounded-lg text-xs font-bold transition-colors"
            >
              <Send className="w-3.5 h-3.5" />
              <span>{sendMutation.isPending ? 'Thinking...' : 'Send'}</span>
            </button>
          </form>
        </div>
      </div>
    </div>
  );
};
