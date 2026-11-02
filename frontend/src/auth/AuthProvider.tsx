import { createContext, useContext, useRef, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { configureSession } from '../api/client';
import { identityApi } from '../api/operations';
import type { Tokens, User } from '../api/types';

interface Auth {
  user: User | null;
  login: (email: string, password: string) => Promise<void>;
  logout: () => Promise<void>;
}
const Context = createContext<Auth | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null);
  const credentials = useRef<Tokens | null>(null);
  const refreshing = useRef<{ generation: number; promise: Promise<boolean> } | null>(null);
  const generation = useRef(0);
  const cache = useQueryClient();

  function clear() {
    generation.current++;
    credentials.current = null;
    configureSession(null, null);
    setUser(null);
    cache.clear();
  }
  async function refresh(): Promise<boolean> {
    if (refreshing.current?.generation === generation.current) return refreshing.current.promise;
    const current = credentials.current;
    if (!current) return false;
    const started = generation.current;
    const promise = (async () => {
      try {
        const next = await identityApi.refresh(current.refreshToken);
        if (started !== generation.current) return false;
        credentials.current = next;
        configureSession(next.accessToken, refresh);
        return true;
      } catch {
        if (started === generation.current) clear();
        return false;
      } finally {
        if (refreshing.current?.generation === started) refreshing.current = null;
      }
    })();
    refreshing.current = { generation: started, promise };
    return promise;
  }
  async function login(email: string, password: string) {
    clear();
    const started = generation.current;
    const tokens = await identityApi.login(email, password);
    if (started !== generation.current) return;
    credentials.current = tokens;
    configureSession(tokens.accessToken, refresh);
    try {
      const identity = await identityApi.me();
      if (started === generation.current) setUser(identity);
    } catch (error) {
      if (started === generation.current) clear();
      throw error;
    }
  }
  async function logout() {
    // Identity revokes the family even when this member has already rotated.
    const token = credentials.current?.refreshToken;
    clear();
    if (token) await identityApi.logout(token);
  }
  return <Context.Provider value={{ user, login, logout }}>{children}</Context.Provider>;
}

export function useAuth() {
  const auth = useContext(Context);
  if (!auth) throw new Error('AuthProvider is required');
  return auth;
}
