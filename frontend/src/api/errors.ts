export function extractApiErrorMessage(err: unknown, fallback: string): string {
  const anyErr = err as {
    response?: {
      data?: {
        detail?: unknown;
        message?: unknown;
        title?: unknown;
        error?: unknown;
      };
    };
    message?: unknown;
  };
  const data = anyErr?.response?.data;
  if (typeof data?.detail === 'string' && data.detail.trim()) {
    return data.detail;
  }
  if (typeof data?.message === 'string' && data.message.trim()) {
    return data.message;
  }
  if (typeof data?.title === 'string' && data.title.trim()) {
    return data.title;
  }
  if (typeof data?.error === 'string' && data.error.trim()) {
    return data.error;
  }
  if (!anyErr?.response && typeof anyErr?.message === 'string' && anyErr.message.trim()) {
    return anyErr.message;
  }
  return fallback;
}
