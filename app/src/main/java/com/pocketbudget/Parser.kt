package com.pocketbudget

object Parser {
    private val AMT = Regex("(?:rs\\.?|inr|₹)\\s*([0-9,]+(?:\\.[0-9]+)?)", RegexOption.IGNORE_CASE)
    private val MER = Regex("(?:\\bat|\\bto|towards|vpa|info[:\\-])\\s+([A-Za-z0-9 @._&*-]{2,30}?)(?=\\s+on\\b|\\s+ref|\\s+avl|[.,]|\\s*$)", RegexOption.IGNORE_CASE)
    private val KIND = Regex("debited|credited|spent|paid|withdrawn|received|purchase|deposited", RegexOption.IGNORE_CASE)
    private val CREDIT = Regex("credited|received|deposited|refund", RegexOption.IGNORE_CASE)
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

    fun parse(body: String, time: Long): Tx? {
        val a = AMT.find(body) ?: return null
        if (!KIND.containsMatchIn(body)) return null
        val amt = a.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val debit = !CREDIT.containsMatchIn(body) || body.contains("debited", true)
        val merchant = MER.find(body)?.groupValues?.get(1)?.trim() ?: "Bank transaction"
        val cat = KEYS.entries.firstOrNull { it.value.containsMatchIn(body) }?.key ?: "Other"
        val id = body.hashCode().toString() + "-" + (time / 86_400_000L)
        return Tx(id, amt, debit, merchant, cat, time)
    }
}
