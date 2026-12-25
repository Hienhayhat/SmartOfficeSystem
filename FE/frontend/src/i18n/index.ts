import i18n from 'i18next'
import { initReactI18next } from 'react-i18next'
import en from './locales/en/common.json'
import vi from './locales/vi/common.json'

const saved = localStorage.getItem('smart-office-language')
const language: 'en' | 'vi' = saved === 'vi' || saved === 'en' ? saved : 'en'

void i18n.use(initReactI18next).init({
  resources: { en: { translation: en }, vi: { translation: vi } },
  lng: language,
  fallbackLng: 'en',
  interpolation: { escapeValue: false },
})

i18n.on('languageChanged', (lng) => {
  localStorage.setItem('smart-office-language', lng === 'vi' ? 'vi' : 'en')
})

export default i18n
