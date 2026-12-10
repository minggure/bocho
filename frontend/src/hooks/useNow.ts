import { useEffect, useState } from 'react'

/** 1초마다 바뀌는 "지금" — "3초 전" 같은 글자가 저절로 늘어나게 */
export function useNow(intervalMs = 1000): number {
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), intervalMs)
    return () => window.clearInterval(timer)
  }, [intervalMs])
  return now
}
