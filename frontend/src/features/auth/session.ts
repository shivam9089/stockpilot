import { create } from 'zustand'
import type { AuthResponse, Me } from '@/lib/types'

type Status = 'loading' | 'authenticated' | 'anonymous'

interface SessionState {
  status: Status
  /** Kept in memory only, never localStorage: XSS can't steal what isn't stored. */
  accessToken: string | null
  user: Me | null
  signIn: (res: AuthResponse) => void
  setUser: (user: Me) => void
  signOut: () => void
}

export const useSession = create<SessionState>((set) => ({
  status: 'loading',
  accessToken: null,
  user: null,
  signIn: (res) => set({ status: 'authenticated', accessToken: res.accessToken, user: res.user }),
  setUser: (user) => set({ user }),
  signOut: () => set({ status: 'anonymous', accessToken: null, user: null }),
}))
