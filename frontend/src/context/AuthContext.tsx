import React, { createContext, useContext, useState, useEffect, useCallback, useRef } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import api, {
  getAccessToken,
  refreshSessionSingleFlight,
  registerAuthCallbacks,
  setAccessToken,
} from '../api/client';
import { User, Organization, AuthResponse, ApiResponse, Role } from '../types';

interface AuthContextType {
  user: User | null;
  organization: Organization | null;
  token: string | null;
  isAuthenticated: boolean;
  isLoading: boolean;
  login: (email: string, password: string) => Promise<void>;
  guestLogin: () => Promise<void>;
  register: (data: {
    email: string;
    password: string;
    firstName?: string;
    lastName?: string;
    fullName?: string;
    role?: Role;
    organizationName?: string;
    organizationSlug?: string;
  }) => Promise<void>;
  logout: () => Promise<void>;
  hasRole: (roles: Role[]) => boolean;
}

const AuthContext = createContext<AuthContextType | undefined>(undefined);

const purgeLegacyBrowserStorage = () => {
  try {
    localStorage.removeItem('opspilot_access_token');
    localStorage.removeItem('opspilot_user');
    localStorage.removeItem('opspilot_org');
    sessionStorage.removeItem('opspilot_access_token');
  } catch {
    // Ignore storage access errors in constrained browser environments
  }
};

export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const queryClient = useQueryClient();
  const [user, setUser] = useState<User | null>(null);
  const [organization, setOrganization] = useState<Organization | null>(null);
  const [token, setToken] = useState<string | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(true);
  const previousUserIdRef = useRef<string | null>(null);

  const applySession = useCallback(
    (authData: AuthResponse) => {
      const nextUserId = authData.user?.id ?? null;
      if (previousUserIdRef.current && previousUserIdRef.current !== nextUserId) {
        queryClient.clear();
      }
      previousUserIdRef.current = nextUserId;
      setAccessToken(authData.accessToken);
      setToken(authData.accessToken);
      setUser(authData.user);
      setOrganization(authData.organization ?? null);
    },
    [queryClient]
  );

  const clearSessionState = useCallback(() => {
    previousUserIdRef.current = null;
    setAccessToken(null);
    setToken(null);
    setUser(null);
    setOrganization(null);
    queryClient.clear();
    purgeLegacyBrowserStorage();
  }, [queryClient]);

  useEffect(() => {
    registerAuthCallbacks({
      onTokenRefreshed: applySession,
      onAuthFailure: clearSessionState,
    });
    return () => {
      registerAuthCallbacks(null);
    };
  }, [applySession, clearSessionState]);

  useEffect(() => {
    let active = true;
    purgeLegacyBrowserStorage();

    const restoreSession = async () => {
      try {
        if (!getAccessToken()) {
          const restored = await refreshSessionSingleFlight();
          if (active && restored?.accessToken && restored.user) {
            applySession(restored);
          }
        }
      } finally {
        if (active) {
          setIsLoading(false);
        }
      }
    };

    restoreSession();

    return () => {
      active = false;
    };
  }, [applySession]);

  const login = async (email: string, password: string) => {
    const res = await api.post<ApiResponse<AuthResponse>>('/auth/login', { email, password });
    applySession(res.data.data);
  };

  const guestLogin = async () => {
    const res = await api.post<ApiResponse<AuthResponse>>('/auth/guest');
    if (!res.data?.data) {
      throw new Error('Guest login did not return a valid session');
    }
    applySession(res.data.data);
  };

  const register = async (data: {
    email: string;
    password: string;
    firstName?: string;
    lastName?: string;
    fullName?: string;
    role?: Role;
    organizationName?: string;
    organizationSlug?: string;
  }) => {
    const res = await api.post<ApiResponse<AuthResponse>>('/auth/register', data);
    applySession(res.data.data);
  };

  const logout = async () => {
    try {
      await api.post('/auth/logout', {});
    } catch {
      // Ignore network errors on logout
    } finally {
      clearSessionState();
    }
  };

  const hasRole = (roles: Role[]): boolean => {
    if (!user) return false;
    return roles.includes(user.role);
  };

  return (
    <AuthContext.Provider
      value={{
        user,
        organization,
        token,
        isAuthenticated: !!token && !!user,
        isLoading,
        login,
        guestLogin,
        register,
        logout,
        hasRole,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
};

export const useAuth = () => {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return context;
};
