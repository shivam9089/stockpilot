import { expect, test, type Page } from '@playwright/test'

// The whole journey of a new shop: sign up → supplier + product → purchase order received into stock →
// sale at the POS → the sale shows up in the reports and in the stock.
test('register → catalog → PO receive → POS sale → report', async ({ page }) => {
  const run = crypto.randomUUID().slice(0, 8)
  const product = `Paracetamol ${run}`
  const sku = `PCM-${run}`.toUpperCase()
  const supplier = `Acme Pharma ${run}`

  await test.step('register', async () => {
    await page.goto('/register')
    await page.getByLabel('Business name').fill(`E2E Medicals ${run}`)
    await page.getByLabel('First store').fill('MG Road')
    await page.getByLabel('Your name').fill('Asha Verma')
    await page.getByLabel('Email').fill(`owner-${run}@e2e.test`)
    await page.getByLabel('Password').fill('Passw0rd!e2e')
    await page.getByRole('button', { name: 'Create account' }).click()
    await expect(page.getByRole('heading', { name: 'Hi Asha' })).toBeVisible()
  })

  await test.step('add a supplier', async () => {
    await page.goto('/catalog/setup')
    await page.getByRole('button', { name: 'Add supplier' }).click()
    await page.getByLabel('Name', { exact: true }).fill(supplier)
    await page.getByRole('button', { name: 'Save' }).click()
    await expect(page.getByRole('cell', { name: supplier })).toBeVisible()
  })

  await test.step('create a product', async () => {
    await page.goto('/products/new')
    await page.getByLabel('Name', { exact: true }).fill(product)
    await page.getByLabel('Preferred supplier').selectOption({ label: supplier })
    await page.getByLabel('Pack', { exact: true }).fill('Strip of 10')
    await page.getByLabel('SKU').fill(sku)
    await page.getByLabel('MRP ₹').fill('50')
    await page.getByLabel('Selling price ₹').fill('45')
    await page.getByLabel('Cost price ₹').fill('30')
    await page.getByRole('button', { name: 'Create product' }).click()
    await expect(page).toHaveURL(/\/products\/\d+$/)
  })

  await test.step('order 20 and receive them', async () => {
    await page.goto('/purchase-orders/new')
    await page.getByLabel('Supplier', { exact: true }).selectOption({ label: `${supplier} (no email)` })
    await pick(page, page.getByLabel('Add an item'), sku)
    await page.getByLabel(/^Quantity of /).fill('20')
    await page.getByRole('button', { name: 'Save draft' }).click()
    await expect(page).toHaveURL(/\/purchase-orders\/\d+$/)

    await page.getByRole('button', { name: 'Mark as sent' }).click()
    await page.getByRole('button', { name: 'Receive delivery' }).click()
    const dialog = page.getByRole('dialog')
    await dialog.getByLabel(/^Batch number of /).fill(`B-${run}`)
    await dialog.getByLabel(/^Expiry of /).fill(nextYear())
    await dialog.getByRole('button', { name: 'Record delivery' }).click()
    await expect(page.getByText('Order fully received')).toBeVisible()
    await expect(dialog).toBeHidden()
  })

  await test.step('sell 3 at the POS', async () => {
    await page.goto('/pos')
    await pick(page, page.getByPlaceholder('Scan barcode, or type SKU / name…'), sku)
    await page.getByRole('button', { name: 'One more' }).click()
    await page.getByRole('button', { name: 'One more' }).click()
    await expect(page.getByLabel(/^Quantity of /)).toHaveValue('3')
    await page.getByRole('button', { name: 'Rest' }).first().click() // pay it all in cash
    await page.getByRole('button', { name: /^Charge ₹135\.00/ }).click()
    await expect(page.getByRole('dialog').getByText('Paid · ₹135.00')).toBeVisible()
    await page.getByRole('button', { name: /^New sale/ }).click()
  })

  await test.step('the sale is in the reports and the stock', async () => {
    await page.goto('/reports')
    await page.getByRole('tab', { name: 'Best sellers' }).click()
    await expect(page.getByText(product).first()).toBeVisible()

    await page.goto(`/inventory?q=${sku}`)
    await expect(page.getByRole('row', { name: new RegExp(product) })).toContainText('17')
  })
})

/** Types into an item search box and picks the first match with Enter (like a barcode scanner). */
async function pick(page: Page, box: ReturnType<Page['getByLabel']>, code: string) {
  await box.fill(code)
  await expect(page.getByRole('listbox').getByRole('option').first()).toContainText(code)
  await box.press('Enter')
}

function nextYear() {
  const d = new Date()
  return `${d.getFullYear() + 1}-${String(d.getMonth() + 1).padStart(2, '0')}-15`
}
