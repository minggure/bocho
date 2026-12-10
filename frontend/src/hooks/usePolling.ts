import { useCallback, useEffect, useRef, useState } from 'react'

export interface PollingState<T> {
  /** 마지막으로 받은 값. 아직 없으면 undefined */
  data: T | undefined
  /** 마지막 요청이 실패했으면 그 오류(이전 data는 그대로 남아 있다) */
  error: unknown
  /** 마지막으로 성공한 시각(ms) */
  updatedAt: number | undefined
  /** 지금 바로 다시 불러오기 */
  refresh: () => void
}

/**
 * 주기적으로 API를 불러오는 훅(폴링). 백엔드의 @Scheduled(fixedDelay)와 비슷하다.
 * - 처음 한 번 바로 부르고, intervalMs마다 다시 부른다(null이면 한 번만)
 * - 브라우저 탭이 안 보이는 동안은 부르지 않고, 다시 보이면 바로 한 번 부른다
 * - key가 바뀌면(예: 페이지 번호) 바로 다시 부른다
 * - 실패해도 이전 값은 지우지 않는다(잠깐 끊겨도 화면이 비지 않게)
 */
export function usePolling<T>(loader: () => Promise<T>, intervalMs: number | null, key: string): PollingState<T> {
  const [state, setState] = useState<{ data?: T; error?: unknown; updatedAt?: number }>({})
  const [reloadCount, setReloadCount] = useState(0)
  const loaderRef = useRef(loader)

  // 매번 새로 만들어지는 loader 함수를 최신 것으로 바꿔 둔다(타이머는 다시 만들지 않음)
  useEffect(() => {
    loaderRef.current = loader
  })

  useEffect(() => {
    // 화면을 떠났거나 key가 바뀐 뒤 늦게 도착한 응답은 버린다(옛 응답이 새 화면 값을 덮어쓰지 않게)
    let cancelled = false
    const load = async () => {
      try {
        const data = await loaderRef.current()
        if (!cancelled) setState({ data, error: undefined, updatedAt: Date.now() })
      } catch (error) {
        if (!cancelled) setState((prev) => ({ ...prev, error }))
      }
    }
    // void = "결과(Promise)를 기다리지 않고 시작만 한다"는 표시. 오류는 load 안의 catch가 처리한다
    void load()
    const timer = intervalMs === null ? undefined : window.setInterval(() => {
      if (!document.hidden) void load()
    }, intervalMs)
    const onVisibilityChange = () => {
      if (!document.hidden && intervalMs !== null) void load()
    }
    document.addEventListener('visibilitychange', onVisibilityChange)
    return () => {
      cancelled = true
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange', onVisibilityChange)
    }
  }, [intervalMs, key, reloadCount])

  const refresh = useCallback(() => setReloadCount((n) => n + 1), [])
  return { data: state.data, error: state.error, updatedAt: state.updatedAt, refresh }
}
