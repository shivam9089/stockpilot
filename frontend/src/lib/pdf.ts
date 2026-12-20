import { api } from './api'

/**
 * PDFs need the Authorization header, so they can't be plain links: fetch as a blob and open it in
 * a new tab, where the browser's viewer prints it. The tab is opened first (inside the click) so
 * pop-up blockers allow it.
 */
export async function openPdf(path: string) {
  const tab = window.open('', '_blank')
  try {
    const { data } = await api.get<Blob>(path, { responseType: 'blob' })
    const url = URL.createObjectURL(data)
    if (tab) tab.location.href = url
    else window.location.href = url
    setTimeout(() => URL.revokeObjectURL(url), 60_000)
  } catch (err) {
    tab?.close()
    throw err
  }
}
