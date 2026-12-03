import {
  apiClient,
  clearAccessToken,
  getAccessToken,
  restoreAccessToken,
  SESSION_EXPIRED_EVENT,
  setAccessToken,
} from './client';

const response = (
  status: number,
  body: unknown,
  jsonBody: unknown = body,
) => ({
  status,
  ok: status >= 200 && status < 300,
  text: jest.fn().mockResolvedValue(typeof body === 'string' ? body : JSON.stringify(body)),
  json: jest.fn().mockResolvedValue(jsonBody),
});

describe('apiClient session refresh', () => {
  const originalFetch = global.fetch;

  beforeEach(() => {
    clearAccessToken();
    localStorage.clear();
  });

  afterEach(() => {
    global.fetch = originalFetch;
  });

  test('refreshes an expired access token and repeats the protected request', async () => {
    const fetchMock = jest.fn()
      .mockResolvedValueOnce(response(401, { message: 'Unauthorized' }) as any)
      .mockResolvedValueOnce(response(200, {}, { access_token: 'new-access-token' }) as any)
      .mockResolvedValueOnce(response(200, { close: true }) as any);
    global.fetch = fetchMock as any;

    const result = await apiClient<{ close: boolean }>({
      api: '/admin/event/status',
      method: 'PUT',
      values: { close: true },
      token: 'expired-access-token',
    });

    expect(result.data).toEqual({ close: true });
    expect(getAccessToken()).toBe('new-access-token');
    expect(localStorage.getItem('token')).toBeNull();
    expect(fetchMock).toHaveBeenCalledTimes(3);
    expect((fetchMock.mock.calls[2][1]?.headers as Record<string, string>).Authorization)
      .toBe('Bearer new-access-token');
  });

  test('clears the browser session and announces when the refresh cookie expired', async () => {
    setAccessToken('expired-access-token');
    const expiredListener = jest.fn();
    window.addEventListener(SESSION_EXPIRED_EVENT, expiredListener);

    global.fetch = jest.fn()
      .mockResolvedValueOnce(response(401, { message: 'Unauthorized' }) as any)
      .mockResolvedValueOnce(response(401, { message: 'Unauthorized' }) as any) as any;

    const result = await apiClient({
      api: '/admin/event/status',
      method: 'PUT',
      values: { close: true },
      token: 'expired-access-token',
    });

    expect(result.status).toBe(401);
    expect(getAccessToken()).toBeNull();
    expect(expiredListener).toHaveBeenCalledTimes(1);

    window.removeEventListener(SESSION_EXPIRED_EVENT, expiredListener);
  });

  test('restores the in-memory access token through the HttpOnly refresh cookie', async () => {
    global.fetch = jest.fn()
      .mockResolvedValueOnce(response(200, {}, { access_token: 'restored-access-token' }) as any) as any;

    const token = await restoreAccessToken();

    expect(token).toBe('restored-access-token');
    expect(getAccessToken()).toBe('restored-access-token');
    expect(localStorage.getItem('token')).toBeNull();
    expect(global.fetch).toHaveBeenCalledWith(
      expect.stringContaining('/auth/refresh'),
      expect.objectContaining({ credentials: 'include' }),
    );
  });
});
