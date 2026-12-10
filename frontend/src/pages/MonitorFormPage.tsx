import { useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { ApiError, errorMessage } from '../api/client'
import { createMonitor, getMonitor, updateMonitor } from '../api/monitors'
import type { Monitor, MonitorType } from '../api/types'
import { ErrorPanel } from '../components/common'
import { useToast } from '../components/Toast'
import { checkForm, EMPTY_FORM, fieldErrorMap, formFromMonitor, TARGET_HINT, toRequest, type MonitorForm, type WebhookChoice } from '../lib/form'

/** 등록(/monitors/new)·수정(/monitors/:id/edit) 화면. 수정이면 기존 값을 먼저 불러온다 */
export default function MonitorFormPage() {
  const params = useParams()
  const id = params.id ? Number(params.id) : null
  const [monitor, setMonitor] = useState<Monitor | null>(null)
  const [loadError, setLoadError] = useState<unknown>(undefined)
  const [reload, setReload] = useState(0)

  useEffect(() => {
    if (id === null) return
    let cancelled = false
    getMonitor(id)
      .then((m) => {
        if (!cancelled) {
          setMonitor(m)
          setLoadError(undefined)
        }
      })
      .catch((error: unknown) => {
        if (!cancelled) setLoadError(error)
      })
    return () => {
      cancelled = true
    }
  }, [id, reload])

  if (id === null) {
    return <FormBody mode="create" initial={EMPTY_FORM} />
  }
  if (!monitor) {
    return loadError ? <ErrorPanel error={loadError} onRetry={() => setReload((n) => n + 1)} /> : <p className="muted">불러오는 중…</p>
  }
  // key가 바뀌면 React가 FormBody를 새로 만든다 → 다른 모니터 수정 화면으로 가면 입력 칸이 그 모니터 값으로 새로 채워짐
  return <FormBody key={monitor.id} mode="edit" initial={formFromMonitor(monitor)} monitor={monitor} />
}

function FormBody({ mode, initial, monitor }: { mode: 'create' | 'edit'; initial: MonitorForm; monitor?: Monitor }) {
  const navigate = useNavigate()
  const toast = useToast()
  const [form, setForm] = useState<MonitorForm>(initial)
  /** 서버가 돌려준 칸별 오류 { name: "필수 입력입니다." } */
  const [errors, setErrors] = useState<Record<string, string>>({})
  const [formError, setFormError] = useState<string | null>(null)
  const [saving, setSaving] = useState(false)
  const savingRef = useRef(false)

  /** 칸 하나 바꾸기. 그 칸의 오류 글자는 지운다 */
  const set = <K extends keyof MonitorForm>(key: K, value: MonitorForm[K]) => {
    setForm((f) => ({ ...f, [key]: value }))
    setErrors((e) => {
      const next = { ...e }
      delete next[key === 'webhookUrl' || key === 'webhookChoice' ? 'discordWebhookUrl' : key]
      return next
    })
  }

  const submit = async (event: FormEvent) => {
    event.preventDefault()
    if (savingRef.current) return
    // 서버에 보내기 전에 화면에서만 막는 규칙(서버는 "" = 삭제로 받으므로 실수로 지워지지 않게)
    const localErrors = checkForm(form, mode)
    if (Object.keys(localErrors).length > 0) {
      setErrors(localErrors)
      setFormError('입력값을 확인하세요. 빨간 글자가 있는 칸을 고치면 됩니다.')
      return
    }
    savingRef.current = true
    setSaving(true)
    setFormError(null)
    try {
      const body = toRequest(form, mode)
      const saved = mode === 'create' ? await createMonitor(body) : await updateMonitor(monitor!.id, body)
      toast(mode === 'create' ? `"${saved.name}" 모니터를 등록했습니다. 곧 첫 확인을 합니다.` : '저장했습니다.')
      navigate(`/monitors/${saved.id}`)
    } catch (error) {
      if (error instanceof ApiError && error.fieldErrors.length > 0) {
        setErrors(fieldErrorMap(error.fieldErrors))
        setFormError('입력값을 확인하세요. 빨간 글자가 있는 칸을 고치면 됩니다.')
      } else {
        setFormError(errorMessage(error))
      }
    } finally {
      savingRef.current = false
      setSaving(false)
    }
  }

  const isHttp = form.type === 'HTTP'
  return (
    <form className="card form" onSubmit={submit} noValidate>
      <div className="page-header">
        <h1>{mode === 'create' ? '모니터 등록' : '모니터 수정'}</h1>
        <Link to={mode === 'create' ? '/' : `/monitors/${monitor!.id}`} className="muted">
          취소
        </Link>
      </div>
      {formError && (
        <div className="form-error" role="alert">
          {formError}
        </div>
      )}

      <Field label="이름" error={errors.name}>
        <input value={form.name} onChange={(e) => set('name', e.target.value)} placeholder="예: 배차 ERP 1호기" maxLength={100} />
      </Field>

      <Field label="방식" error={errors.type}>
        <div className="radio-row">
          {(['HTTP', 'TCP', 'PING'] as MonitorType[]).map((t) => (
            <label key={t}>
              <input type="radio" name="type" checked={form.type === t} onChange={() => set('type', t)} /> {t}
            </label>
          ))}
        </div>
      </Field>

      <Field label="대상" error={errors.target} hint={TARGET_HINT[form.type]}>
        <input value={form.target} onChange={(e) => set('target', e.target.value)} />
      </Field>

      <div className="row">
        <Field label="확인 주기(초)" error={errors.intervalSeconds} hint="30 ~ 86400">
          <input type="number" value={form.intervalSeconds} onChange={(e) => set('intervalSeconds', e.target.value)} />
        </Field>
        <Field label="제한 시간(초)" error={errors.timeoutSeconds} hint="1 ~ 30, 확인 주기보다 작게">
          <input type="number" value={form.timeoutSeconds} onChange={(e) => set('timeoutSeconds', e.target.value)} />
        </Field>
      </div>

      {isHttp && (
        <div className="row">
          <Field label="정상 응답 코드 최소" error={errors.expectedStatusMin}>
            <input type="number" value={form.expectedStatusMin} onChange={(e) => set('expectedStatusMin', e.target.value)} />
          </Field>
          <Field label="정상 응답 코드 최대" error={errors.expectedStatusMax}>
            <input type="number" value={form.expectedStatusMax} onChange={(e) => set('expectedStatusMax', e.target.value)} />
          </Field>
        </div>
      )}

      <Field
        label="디스코드 Webhook"
        error={errors.discordWebhookUrl}
        hint="https://discord.com/api/webhooks/숫자/긴문자열 — 비밀번호처럼 다루세요. 저장한 뒤에는 끝 4자리만 보입니다."
      >
        {mode === 'edit' && (
          <div className="radio-row">
            {(
              [
                ['keep', monitor?.hasDiscordWebhook ? `변경 안 함 (지금: ${monitor.discordWebhookMasked})` : '변경 안 함 (지금: 없음)'],
                ['replace', '새 주소 입력'],
                ['remove', '삭제 (알림 안 보냄)'],
              ] as [WebhookChoice, string][]
            ).map(([value, label]) => (
              <label key={value}>
                <input type="radio" name="webhookChoice" checked={form.webhookChoice === value} onChange={() => set('webhookChoice', value)} /> {label}
              </label>
            ))}
          </div>
        )}
        {(mode === 'create' || form.webhookChoice === 'replace') && (
          <input
            value={form.webhookUrl}
            onChange={(e) => set('webhookUrl', e.target.value)}
            placeholder={mode === 'create' ? '비우면 알림을 보내지 않습니다' : '새 Webhook 주소'}
            autoComplete="off"
            spellCheck={false}
          />
        )}
      </Field>

      <div className="form-actions">
        <button type="submit" className="primary" disabled={saving}>
          {saving ? '저장 중…' : mode === 'create' ? '등록' : '저장'}
        </button>
      </div>
    </form>
  )
}

function Field({ label, error, hint, children }: { label: string; error?: string; hint?: string; children: ReactNode }) {
  return (
    <div className={`field${error ? ' has-error' : ''}`}>
      <label className="field-label">{label}</label>
      {children}
      {error && <div className="field-error">{error}</div>}
      {hint && <div className="field-hint">{hint}</div>}
    </div>
  )
}
