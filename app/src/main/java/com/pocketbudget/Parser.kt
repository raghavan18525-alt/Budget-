package com.pocketbudget

object Parser {
    private val AMT = Regex("(?:\\brs\\.?|\\binr|₹)\\s*([0-9,]+(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)
    private val MER = Regex("(?:\\bat|\\bto|towards|vpa|info[:\\-])\\s+([A-Za-z0-9 @._&*-]{2,30}?)(?=\\s+on\\b|\\s+ref|\\s+avl|[.,]|\\s*$)", RegexOption.IGNORE_CASE)
    // Wider list than before: many banks say "sent", "txn", "transferred", "debit" ... not only "debited"
    private val KIND = Regex("debit|credit|spent|paid|payment|sent|transferred|transfer|withdrawn|withdrawal|received|purchase|deposited|refund|txn|transaction|charged|autopay|mandate|emi", RegexOption.IGNORE_CASE)
    private val CREDIT = Regex("credited|received|deposited|refund", RegexOption.IGNORE_CASE)
    private val ACCT = Regex("a/c|acct|account|card|upi|vpa|bank|neft|imps|rtgs|wallet|fastag|[Xx*•]{2,}\\d{3,}", RegexOption.IGNORE_CASE)
    private val OTP = Regex("\\botp\\b|one[- ]time password|verification code|do not share", RegexOption.IGNORE_CASE)
    private val STRONG = Regex("debited|credited", RegexOption.IGNORE_CASE)
    // IPO / ASBA money that is only blocked or released, not spent
    private val HOLD = Regex("\\b(?:un)?blk\\b|\\bun?block(?:ed|ing)?\\b|\\bipo\\b|applno", RegexOption.IGNORE_CASE)
    private val DONE = Regex("debited|credited|spent|paid", RegexOption.IGNORE_CASE)
    private val KEYS = linkedMapOf(
        "Food" to Regex("swiggy|zomato|restaurant|cafe|hotel|food|pizza|bakery|mart|grocer|bigbasket|blinkit|zepto", RegexOption.IGNORE_CASE),
        "Travel" to Regex("uber|ola|irctc|rapido|metro|fuel|petrol|indigo|airlines|redbus|makemytrip|fastag", RegexOption.IGNORE_CASE),
        "Shopping" to Regex("amazon|flipkart|myntra|ajio|mall|store|shop|meesho", RegexOption.IGNORE_CASE),
        "Bills" to Regex("electric|bill|recharge|jio|airtel|vodafone|gas|rent|insurance|emi|broadband|water", RegexOption.IGNORE_CASE),
        "Health" to Regex("pharma|apollo|clinic|hospital|medic|lab|1mg|pharmeasy", RegexOption.IGNORE_CASE),
        "Entertainment" to Regex("netflix|spotify|prime|hotstar|movie|bookmyshow|pvr|game", RegexOption.IGNORE_CASE)
    )

    private val BALW = Regex("\\bbal(?:ance)?s?\\b", RegexOption.IGNORE_CASE)
    private val MASKED = Regex("[Xx*•]{2,}\\d{3,}")
    private val DEC = Regex("\\d+\\.\\d{1,2}")

    /** Balance-only message from a bank (no transaction), e.g. a missed-call balance reply. */
    fun isBalance(body: String): Boolean = BALW.containsMatchIn(body) && MASKED.containsMatchIn(body) && DEC.containsMatchIn(body)

    /** True for any message the app should look at: a bank transaction or a balance reply. OTPs and promotions are left out. */
    fun looksFinancial(body: String): Boolean {
        if (isBalance(body)) return true
        if (!AMT.containsMatchIn(body) || !KIND.containsMatchIn(body)) return false
        if (HOLD.containsMatchIn(body) && !DONE.containsMatchIn(body)) return false
        if (OTP.containsMatchIn(body) && !STRONG.containsMatchIn(body)) return false
        return ACCT.containsMatchIn(body)
    }

    fun parse(body: String, time: Long): Tx? {
        if (!looksFinancial(body)) return null
        val a = AMT.find(body) ?: return null
        val amt = a.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val debit = !CREDIT.containsMatchIn(body) || body.contains("debited", true)
        val merchant = MER.find(body)?.groupValues?.get(1)?.trim() ?: "Bank transaction"
        val cat = KEYS.entries.firstOrNull { it.value.containsMatchIn(body) }?.key ?: "Other"
        val id = body.hashCode().toString() + "-" + (time / 86_400_000L)
        return Tx(id, amt, debit, merchant, cat, time)
    }
}
