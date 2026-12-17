const SENSITIVE_PARAM_RE = /([?&])(?:token|access_token|refresh_token|auth|api_key|apikey|secret|signature|sig|cookie|session|sid|ticket)=[^&\s#"'<>]*/gi;
const STANDALONE_SECRET_RE = /\b(?:access_token|refresh_token|token|api_key|apikey|cookie|authorization)\s*=\s*[^\s&;,"'<>]+/gi;
const BEARER_RE = /\bBearer\s+[A-Za-z0-9._~+/=-]+/gi;
const FILE_URL_RE = /\bfile:\/\/[^\s"'`,;)\]}>]+/gi;
const WINDOWS_PATH_RE = /(?:[A-Za-z]:[\\/]|\\\\)[^\s"'`,;)\]}>]+/g;
const POSIX_PATH_RE = /(?<=^|[\s(="'\[,])\/(?:[A-Za-z0-9._-]+\/[A-Za-z0-9._~:/@-]*|Users|home|var|tmp|etc|opt|usr|root|mnt|srv|private|Volumes|Library|System|Applications)(?=$|[\s)'"`,;\]}>])/g;

function extractRawMessage(error: unknown): string {
  if (typeof error === 'string') return error;
  if (error instanceof Error) return error.message;
  if (error && typeof error === 'object' && 'message' in error) {
    const message = (error as { message?: unknown }).message;
    if (typeof message === 'string') return message;
  }
  return '';
}

function mapCommonError(message: string): string | null {
  const lower = message.toLowerCase();
  if (/\b(etimedout|timeout|timed out|abort|aborted)\b/.test(lower) || message.includes('超时')) {
    return '请求超时，请稍后重试';
  }
  if (/\b(econnrefused|econnreset|enotfound|err_network|network|failed to fetch|offline|socket hang up)\b/.test(lower) || message.includes('网络错误') || message.includes('无法连接')) {
    return '网络连接异常，请检查网络后重试';
  }
  if (/\b(eacces|eperm|unauthorized|forbidden|permission denied)\b/.test(lower) || /\b(401|403)\b/.test(lower) || message.includes('权限不足')) {
    return '权限不足或登录已失效，请重试';
  }
  return null;
}

function sanitizeMessage(raw: string): string {
  const withoutStack = raw.replace(/\r?\n\s*at\s+[\s\S]*$/, '');
  let text = withoutStack.replace(/[\r\n\t]+/g, ' ');
  text = text.replace(BEARER_RE, '');
  text = text.replace(SENSITIVE_PARAM_RE, '$1');
  text = text.replace(/([?&])&+/g, '$1').replace(/[?&](?=$|[\s"'<>#])/g, '');
  text = text.replace(STANDALONE_SECRET_RE, '');
  text = text.replace(FILE_URL_RE, '');
  text = text.replace(WINDOWS_PATH_RE, '');
  text = text.replace(POSIX_PATH_RE, '');
  text = text.replace(/\(\s*\)/g, '').replace(/\[\s*\]/g, '');
  text = text.replace(/\s+/g, ' ').trim();
  text = text.replace(/^(?:(?:Native)?Error\s*[:：]\s*)+/i, '').trim();
  text = text.replace(/^[,;:：\-–—]+|[,;:：\-–—]+$/g, '').trim();
  return text;
}

export function formatUserError(error: unknown, fallback: string, maxLength = 48): string {
  const raw = extractRawMessage(error).trim();
  if (!raw) return fallback;
  const mapped = mapCommonError(raw);
  const cleaned = mapped ?? sanitizeMessage(raw);
  const resolved = cleaned || fallback;
  if (maxLength <= 0) return resolved;
  const chars = Array.from(resolved);
  if (chars.length <= maxLength) return resolved;
  return `${chars.slice(0, Math.max(1, maxLength - 1)).join('')}…`;
}
