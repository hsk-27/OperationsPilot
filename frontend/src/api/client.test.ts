import { describe, it, expect, beforeEach, vi } from 'vitest';
import type { AxiosAdapter, AxiosResponse, InternalAxiosRequestConfig } from 'axios';
import api, {
  getAccessToken,
  refreshSessionSingleFlight,
  registerAuthCallbacks,
  setAccessToken,
} from './client';
import axios from 'axios';

describe('API client in-memory token and single-flight refresh', () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    setAccessToken(null);
    registerAuthCallbacks(null);
    vi.restoreAllMocks();
  });

  it('stores access token strictly in memory and never persists tokens to Web Storage', () => {
    setAccessToken('jwt-in-memory-123');
    expect(getAccessToken()).toBe('jwt-in-memory-123');
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);

    setAccessToken(null);
    expect(getAccessToken()).toBeNull();
  });

  it('deduplicates concurrent 401 refreshes into a single POST /auth/refresh request and replays queued calls', async () => {
    setAccessToken('expired-jwt');
    let protectedCalls = 0;

    const adapter: AxiosAdapter = vi.fn(async (config: InternalAxiosRequestConfig): Promise<AxiosResponse> => {
      const url = config.url || '';
      const authHeader = config.headers?.Authorization || config.headers?.authorization;
      if (url === '/invoices') {
        protectedCalls++;
        if (authHeader === 'Bearer expired-jwt') {
          const err: any = new Error('Unauthorized');
          err.config = config;
          err.response = { status: 401, statusText: 'Unauthorized', headers: {}, config, data: {} };
          throw err;
        }
        return {
          data: { data: [{ id: 'inv-1' }] },
          status: 200,
          statusText: 'OK',
          headers: {},
          config,
        };
      }
      if (url === '/suppliers') {
        protectedCalls++;
        if (authHeader === 'Bearer expired-jwt') {
          const err: any = new Error('Unauthorized');
          err.config = config;
          err.response = { status: 401, statusText: 'Unauthorized', headers: {}, config, data: {} };
          throw err;
        }
        return {
          data: { data: [{ id: 'sup-1' }] },
          status: 200,
          statusText: 'OK',
          headers: {},
          config,
        };
      }
      throw new Error(`Unexpected adapter URL: ${url}`);
    });

    api.defaults.adapter = adapter;

    const refreshPostSpy = vi.spyOn(axios, 'post').mockImplementation(async (url, _body, config) => {
      expect(url).toBe('/api/v1/auth/refresh');
      expect(config?.withCredentials).toBe(true);
      expect((config?.headers as Record<string, string>)['X-Requested-With']).toBe('XMLHttpRequest');
      await new Promise((r) => setTimeout(r, 15));
      return {
        data: {
          data: {
            accessToken: 'fresh-jwt-456',
            tokenType: 'Bearer',
            expiresInMs: 900000,
            user: {
              id: 'u1',
              email: 'admin@opspilot.io',
              firstName: 'Eleanor',
              lastName: 'Vance',
              role: 'OWNER',
              status: 'ACTIVE',
              createdAt: '',
            },
          },
        },
        status: 200,
        statusText: 'OK',
        headers: {},
        config: {} as InternalAxiosRequestConfig,
      };
    });

    const onTokenRefreshed = vi.fn();
    const onAuthFailure = vi.fn();
    registerAuthCallbacks({ onTokenRefreshed, onAuthFailure });

    const [invRes, supRes] = await Promise.all([api.get('/invoices'), api.get('/suppliers')]);

    expect(refreshPostSpy).toHaveBeenCalledTimes(1);
    expect(protectedCalls).toBe(4); // 2 initial 401s + 2 successful retries
    expect(invRes.data.data[0].id).toBe('inv-1');
    expect(supRes.data.data[0].id).toBe('sup-1');
    expect(getAccessToken()).toBe('fresh-jwt-456');
    expect(onTokenRefreshed).toHaveBeenCalledTimes(1);
    expect(onAuthFailure).not.toHaveBeenCalled();
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);
  });

  it('clears in-memory token and triggers auth failure callback when refresh fails without looping', async () => {
    setAccessToken('stale-jwt');
    const onTokenRefreshed = vi.fn();
    const onAuthFailure = vi.fn();
    registerAuthCallbacks({ onTokenRefreshed, onAuthFailure });

    vi.spyOn(axios, 'post').mockRejectedValue(new Error('401 Unauthorized'));

    const res = await refreshSessionSingleFlight();
    expect(res).toBeNull();
    expect(getAccessToken()).toBeNull();
    expect(onTokenRefreshed).not.toHaveBeenCalled();
    expect(onAuthFailure).toHaveBeenCalledTimes(1);
  });
});
