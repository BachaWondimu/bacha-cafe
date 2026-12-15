"""Optional UI test against Vite or a fresh Compose stack."""
import os
import uuid
from playwright.sync_api import sync_playwright, expect

with sync_playwright() as playwright:
    browser = playwright.chromium.launch(executable_path=os.getenv("CHROMIUM"))
    page = browser.new_page(viewport={"width": 390, "height": 844})
    page.goto(os.getenv("WEB_URL", "http://localhost:8080"))
    page.get_by_role("button", name="+ Add").first.click()
    page.get_by_role("button", name="Register").click()
    page.get_by_label("Email").fill(f"{uuid.uuid4()}@example.org")
    page.get_by_label("Password").fill(str(uuid.uuid4()))
    page.get_by_role("button", name="Create account").click()
    submit = page.get_by_role("button", name="Place pickup order")
    expect(submit).to_be_disabled()
    page.get_by_label("Pay at pickup").check()
    submit.click()
    expect(page.locator("#tickets small").first).to_have_text("UNPAID", timeout=30000)
    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
    page.get_by_role("button", name="Cancel order").click()
    expect(page.locator("#tickets small").first).to_have_text("CANCELLED", timeout=15000)
    browser.close()
    print("Mobile pickup and cancellation passed")
