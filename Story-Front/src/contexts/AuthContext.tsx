import React, { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import { authApi } from '../api/auth';
import { SESSION_EXPIRED_EVENT } from '../api/client';
import { landingPath } from '../utils/access';

interface AuthContextValue {
  role: string | null;
  permissions: string[];
  initialized: boolean;
  sessionExpired: boolean;
  dismissSessionExpired: () => void;
  signIn: (accessToken: string) => Promise<string>;
  signOut: () => Promise<void>;
  refreshSession: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined);

export const AuthProvider = ({ children }: { children: React.ReactNode }) => {
  const [role, setRole] = useState<string | null>(null);
  const [permissions, setPermissions] = useState<string[]>([]);
  const [initialized, setInitialized] = useState(false);
  const [sessionExpired, setSessionExpired] = useState(false);

  const dismissSessionExpired = useCallback(() => setSessionExpired(false), []);

  const refreshSession = useCallback(async () => {
    const token = localStorage.getItem('token');
    if (!token) {
      setRole(null);
      setPermissions([]);
      setInitialized(true);
      return;
    }

    try {
      const response = await authApi.me(token);
      if (response.data?.role) {
        setRole(response.data.role);
        setPermissions(response.data.permissions ?? []);
      } else {
        localStorage.removeItem('token');
        setRole(null);
        setPermissions([]);
      }
    } catch {
      localStorage.removeItem('token');
      setRole(null);
      setPermissions([]);
    } finally {
      setInitialized(true);
    }
  }, []);

  useEffect(() => {
    void refreshSession();
  }, [refreshSession]);

  useEffect(() => {
    const handleSessionExpired = () => {
      localStorage.removeItem('token');
      setRole(null);
      setPermissions([]);
      setInitialized(true);
      setSessionExpired(true);
    };
    window.addEventListener(SESSION_EXPIRED_EVENT, handleSessionExpired);
    return () => window.removeEventListener(SESSION_EXPIRED_EVENT, handleSessionExpired);
  }, []);

  const signIn = useCallback(async (accessToken: string) => {
    setSessionExpired(false);
    localStorage.setItem('token', accessToken);
    try {
      const response = await authApi.me(accessToken);
      const nextRole = response.data?.role;
      if (!nextRole) {
        throw new Error(response.error?.message || 'Не удалось определить роль пользователя');
      }

      setRole(nextRole);
      setPermissions(response.data?.permissions ?? []);
      return landingPath(response.data?.permissions ?? []);
    } catch (error) {
      localStorage.removeItem('token');
      setRole(null);
      setPermissions([]);
      throw error;
    } finally {
      setInitialized(true);
    }
  }, []);

  const signOut = useCallback(async () => {
    setSessionExpired(false);
    try {
      await authApi.logout();
    } catch {
      // Local logout must still complete when the server is temporarily unavailable.
    } finally {
      localStorage.removeItem('token');
      setRole(null);
      setPermissions([]);
    }
  }, []);

  const value = useMemo(
    () => ({
      role,
      permissions,
      initialized,
      sessionExpired,
      dismissSessionExpired,
      signIn,
      signOut,
      refreshSession,
    }),
    [role, permissions, initialized, sessionExpired, dismissSessionExpired, signIn, signOut, refreshSession]
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
};

export const useAuth = () => {
  const context = useContext(AuthContext);
  if (!context) {
    throw new Error('useAuth must be used inside AuthProvider');
  }
  return context;
};
