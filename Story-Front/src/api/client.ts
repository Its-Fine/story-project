export const API_BASE_URL = process.env.REACT_APP_ADMIN_URL || '/api/v1';
export const PARTICIPANT_BASE_URL = process.env.REACT_APP_API_URL || '/api/v1/participant';
export const AUTH_BASE_URL = process.env.REACT_APP_AUTH_URL || '/api/v1';
export const SESSION_EXPIRED_EVENT = 'story:session-expired';

interface ApiRequestConfig {
  api: string;
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  values?: any;
  token?: string | null;
  customHeaders?: Record<string, string>;
  withCredentials?: boolean;
  baseUrl?: string;
}

interface ApiResponse<T = any> {
  status: number;
  data?: T;
  error?: {
    status: number;
    message: string;
    details?: any;
  };
}

const fallbackMessage = (status: number) => {
  switch (status) {
    case 400: return 'Проверьте введённые данные.';
    case 401: return 'Сессия истекла. Войдите снова.';
    case 403: return 'Недостаточно прав для выполнения действия.';
    case 404: return 'Запрошенные данные не найдены.';
    case 409: return 'Данные уже изменились. Обновите страницу и повторите действие.';
    case 410: return 'Приём заявок закрыт.';
    case 413: return 'Файл слишком большой.';
    case 415: return 'Формат файла не поддерживается.';
    default: return status >= 500
      ? 'Сервис временно недоступен. Повторите попытку позже.'
      : 'Не удалось выполнить запрос.';
  }
};

const AUTH_ENDPOINTS_WITHOUT_REFRESH = new Set([
  '/auth/login',
  '/auth/signup',
  '/auth/refresh',
  '/auth/logout',
]);

interface RefreshResult {
  token: string | null;
  unauthorized: boolean;
}

let accessToken: string | null = null;
let refreshRequest: Promise<RefreshResult> | null = null;

export const getAccessToken = () => accessToken;

export const setAccessToken = (token: string | null) => {
  accessToken = token;
  // Remove tokens saved by older frontend versions. Access tokens now live only in memory.
  localStorage.removeItem('token');
};

export const clearAccessToken = () => setAccessToken(null);

const expireBrowserSession = () => {
  clearAccessToken();
  window.dispatchEvent(new Event(SESSION_EXPIRED_EVENT));
};

const requestAccessTokenRefresh = async (): Promise<RefreshResult> => {
  if (!refreshRequest) {
    refreshRequest = (async () => {
      try {
        const response = await fetch(`${AUTH_BASE_URL}/auth/refresh`, {
          method: 'POST',
          credentials: 'include',
          headers: { 'Content-Type': 'application/json' },
        });
        if (!response.ok) {
          clearAccessToken();
          return { token: null, unauthorized: response.status === 401 || response.status === 403 };
        }

        const data = await response.json();
        const refreshedToken = typeof data?.access_token === 'string' ? data.access_token : null;
        if (!refreshedToken) {
          clearAccessToken();
          return { token: null, unauthorized: true };
        }
        setAccessToken(refreshedToken);
        return { token: refreshedToken, unauthorized: false };
      } catch {
        return { token: null, unauthorized: false };
      } finally {
        refreshRequest = null;
      }
    })();
  }
  return refreshRequest;
};

export const restoreAccessToken = async (): Promise<string | null> => {
  if (accessToken) return accessToken;
  return (await requestAccessTokenRefresh()).token;
};

export const apiClient = async <T = any>({
  api,
  method = 'POST',
  values,
  token,
  customHeaders = {},
  withCredentials = false,
  baseUrl = API_BASE_URL,
}: ApiRequestConfig): Promise<ApiResponse<T>> => {
  try {
    const url = `${baseUrl}${api}`;

    const headers: Record<string, string> = {
      'Content-Type': 'application/json',
      ...customHeaders,
    };

    if (token) {
      headers['Authorization'] = `Bearer ${token}`;
    }

    const config: RequestInit = {
      method,
      headers,
      credentials: withCredentials ? 'include' : 'same-origin',
    };

    if (values) {
      if (values instanceof FormData) {
        delete headers['Content-Type'];
        config.body = values;
      } else {
        config.body = JSON.stringify(values);
      }
    }

    let response = await fetch(url, config);

    if (response.status === 401 && token && !AUTH_ENDPOINTS_WITHOUT_REFRESH.has(api)) {
      const refreshResult = await requestAccessTokenRefresh();
      const refreshedToken = refreshResult.token;
      if (refreshedToken) {
        headers.Authorization = `Bearer ${refreshedToken}`;
        response = await fetch(url, config);
        if (response.status === 401) {
          expireBrowserSession();
        }
      } else if (refreshResult.unauthorized) {
        expireBrowserSession();
      }
    }

    const data = await response.text();

    let parsedData;
    try {
      parsedData = data ? JSON.parse(data) : {};
    } catch {
      parsedData = data;
    }

    if (!response.ok) {
      return {
        status: response.status,
        error: {
          status: response.status,
          message: parsedData?.message || fallbackMessage(response.status),
          details: parsedData,
        },
      };
    }

    return {
      status: response.status,
      data: parsedData,
    };
  } catch (error) {
    return {
      status: 500,
      error: {
        status: 500,
        message: error instanceof Error && error.message !== 'Failed to fetch'
          ? error.message
          : 'Не удалось связаться с сервером. Проверьте подключение и повторите попытку.',
      },
    };
  }
};
