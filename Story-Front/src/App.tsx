import React from 'react';
import { BrowserRouter, Routes, Route, Navigate, useLocation } from 'react-router-dom';
import { MainPage } from './pages/MainPage';
import { ApplicationPage } from './pages/ApplicationPage';
import { ProfilePage } from './pages/ProfilePage';
import { AdminPage } from './pages/AdminPage';
import { ProtectedRoute } from './components/ProtectedRoute';
import { Header } from './components/Layout/Header';
import { LanguageSwitcher } from './components/Layout/LanguageSwitcher';
import { Notification } from './components/UI/Notification';
import { AuthProvider, useAuth } from './contexts/AuthContext';
import { LanguageProvider, useLanguage } from './contexts/LanguageContext';
import './styles/global.scss';
import { adminPermissions } from './utils/access';

const AppContent = () => {
  const { role, initialized, sessionExpired, dismissSessionExpired } = useAuth();
  const { t } = useLanguage();
  const location = useLocation();

  if (!initialized) {
    return <div className="app-loading">Загрузка...</div>;
  }

  return (
    <>
      <Notification
        message={t('Сессия истекла. Войдите снова.')}
        type="error"
        isVisible={sessionExpired}
        onClose={dismissSessionExpired}
        duration={10000}
      />
      <LanguageSwitcher />
      {role && location.pathname !== '/' && location.pathname !== '/profile' && <Header role={role} />}
      <Routes>
        <Route path="/" element={<MainPage />} />
        <Route path="/application/:contestId" element={
          <ProtectedRoute requiredPermission="application:write:own">
            <ApplicationPage />
          </ProtectedRoute>
        } />
        <Route path="/profile" element={
          <ProtectedRoute>
            <ProfilePage />
          </ProtectedRoute>
        } />
        <Route path="/admin" element={
          <ProtectedRoute requiredAnyPermissions={adminPermissions}>
            <AdminPage />
          </ProtectedRoute>
        } />
        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </>
  );
};

function App() {
  return (
    <BrowserRouter>
      <AuthProvider>
        <LanguageProvider>
          <AppContent />
        </LanguageProvider>
      </AuthProvider>
    </BrowserRouter>
  );
}

export default App;
