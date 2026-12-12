import { createContext, useContext } from 'react';

export type Tone = 'success' | 'warning' | 'danger' | 'info' | 'neutral';

interface ToastValue {
  show: (message: string, tone?: Tone) => void;
}

export const ToastContext = createContext<ToastValue>({ show: () => undefined });

/** Shows a short confirmation in the toast region. */
export function useToast(): ToastValue {
  return useContext(ToastContext);
}
