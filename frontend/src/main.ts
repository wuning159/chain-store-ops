import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import './styles.css'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', name: 'workspace', component: () => import('./views/WorkspaceView.vue') },
    { path: '/admin', name: 'admin', component: () => import('./views/AdminView.vue') },
    { path: '/planning', name: 'planning', component: () => import('./views/PlanningView.vue') },
    { path: '/follow-up', name: 'follow-up', component: () => import('./views/FollowUpView.vue') },
    { path: '/issue-archive', name: 'issue-archive', component: () => import('./views/IssueArchiveView.vue') },
    { path: '/issue-archive/report', name: 'issue-print-report', component: () => import('./views/IssuePrintReportView.vue') },
    { path: '/reports/weekly', name: 'weekly-report', component: () => import('./views/WeeklyReportView.vue') },
    { path: '/notifications', name: 'notifications', component: () => import('./views/NotificationsView.vue') },
    { path: '/inspections/:id', name: 'inspection', component: () => import('./views/InspectionView.vue') },
    { path: '/issues/report', name: 'issue-report', component: () => import('./views/IssueReportView.vue') },
    { path: '/issues/:id', component: () => import('./views/IssueView.vue') },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
  scrollBehavior: () => ({ top: 0 }),
})

createApp(App).use(router).mount('#app')
