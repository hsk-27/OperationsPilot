import axios from 'axios';
import type { ApiResponse, AuthResponse } from '../types';

let inMemoryAccessToken: string | null = null;
let refreshPromise: Promise<AuthResponse | null> | null = null;

interface AuthClientCallbacks {
  onTokenRefreshed: (auth: AuthResponse) => void;
  onAuthFailure: () => void;
}

let authCallbacks: AuthClientCallbacks | null = null;

export const registerAuthCallbacks = (callbacks: AuthClientCallbacks | null): void => {
  authCallbacks = callbacks;
};

export const setAccessToken = (token: string | null): void => {
  inMemoryAccessToken = token;
};

export const getAccessToken = (): string | null => inMemoryAccessToken;

const api = axios.create({
  baseURL: '/api/v1',
  headers: {
    'Content-Type': 'application/json',
    'X-Requested-With': 'XMLHttpRequest',
  },
  withCredentials: true,
});

export const refreshSessionSingleFlight = async (): Promise<AuthResponse | null> => {
  if (!refreshPromise) {
    refreshPromise = axios
      .post<ApiResponse<AuthResponse>>(
        '/api/v1/auth/refresh',
        {},
        {
          withCredentials: true,
          headers: {
            'Content-Type': 'application/json',
            'X-Requested-With': 'XMLHttpRequest',
          },
        }
      )
      .then((res) => {
        const authData = res.data?.data ?? null;
        if (authData?.accessToken) {
          setAccessToken(authData.accessToken);
          authCallbacks?.onTokenRefreshed(authData);
          return authData;
        }
        setAccessToken(null);
        authCallbacks?.onAuthFailure();
        return null;
      })
      .catch(() => {
        setAccessToken(null);
        authCallbacks?.onAuthFailure();
        return null;
      })
      .finally(() => {
        refreshPromise = null;
      });
  }
  return refreshPromise;
};

api.interceptors.request.use((config) => {
  if (inMemoryAccessToken && config.headers) {
    config.headers.Authorization = `Bearer ${inMemoryAccessToken}`;
  }
  if (config.headers && !config.headers['X-Requested-With']) {
    config.headers['X-Requested-With'] = 'XMLHttpRequest';
  }
  return config;
});

api.interceptors.response.use(
  (response) => response,
  async (error) => {
    const originalRequest = error.config as (typeof error.config & { _retry?: boolean }) | undefined;
    if (
      error.response?.status === 401 &&
      originalRequest &&
      !originalRequest._retry &&
      !originalRequest.url?.includes('/auth/')
    ) {
      originalRequest._retry = true;
      const refreshed = await refreshSessionSingleFlight();
      if (refreshed?.accessToken) {
        originalRequest.headers = originalRequest.headers ?? {};
        originalRequest.headers.Authorization = `Bearer ${refreshed.accessToken}`;
        return api(originalRequest);
      }
    }
    return Promise.reject(error);
  }
);

export default api;
