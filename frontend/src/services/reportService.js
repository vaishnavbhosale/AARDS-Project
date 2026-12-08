import api from './api';

// SE Combine report: JSON preview + PDF download.
const reportService = {
  async fetchSECombineReport({ sessionId, departmentId, year, semester }) {
    const res = await api.get('/analytics/se-combine', {
      params: { sessionId, departmentId, year, semester },
    });
    return res.data.data;
  },

  async exportSECombineReport({ sessionId, departmentId, year, semester }) {
    const res = await api.get('/reports/se-combine', {
      params: { sessionId, departmentId, year, semester },
      responseType: 'blob',
    });
    return res.data;
  },

  async fetchSECombineReconciliation({ sessionId, departmentId, year, semester }) {
    const res = await api.get('/analytics/se-combine/reconciliation', {
      params: { sessionId, departmentId, year, semester },
    });
    return res.data.data;
  },

  async fetchSECombineAbsentees({ sessionId, departmentId, year, semester }) {
    const res = await api.get('/reports/se-combine/absentees', {
      params: { sessionId, departmentId, year, semester },
    });
    return res.data.data;
  },

  async saveSECombineAbsentees(reportId, prns) {
    const res = await api.put(/reports/se-combine//absentees, prns);
    return res.data.data;
  },
};

export default reportService;