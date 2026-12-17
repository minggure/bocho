import { Link, NavLink, Route, Routes } from 'react-router-dom'
import DashboardPage from './pages/DashboardPage'
import IncidentsPage from './pages/IncidentsPage'
import MonitorDetailPage from './pages/MonitorDetailPage'
import MonitorFormPage from './pages/MonitorFormPage'

/**
 * 화면 뼈대: 위쪽 메뉴 + 주소별 화면. 백엔드의 @RequestMapping처럼 "주소 → 화면"을 한곳에 모았다.
 */
export default function App() {
  return (
    <>
      <header className="topbar">
        <Link to="/" className="brand">
          <img src="/favicon.svg" alt="" width="26" height="26" className="brand-logo" />
          Bocho <span>보초</span>
        </Link>
        <nav>
          <NavLink to="/" end>
            대시보드
          </NavLink>
          <NavLink to="/incidents">장애 이력</NavLink>
          <NavLink to="/monitors/new" className="nav-primary">
            + 모니터 등록
          </NavLink>
        </nav>
      </header>
      <main className="container">
        <Routes>
          <Route path="/" element={<DashboardPage />} />
          <Route path="/monitors/new" element={<MonitorFormPage />} />
          <Route path="/monitors/:id" element={<MonitorDetailPage />} />
          <Route path="/monitors/:id/edit" element={<MonitorFormPage />} />
          <Route path="/incidents" element={<IncidentsPage />} />
          <Route
            path="*"
            element={
              <div className="card empty">
                없는 화면입니다. <Link to="/">대시보드로</Link>
              </div>
            }
          />
        </Routes>
      </main>
    </>
  )
}
