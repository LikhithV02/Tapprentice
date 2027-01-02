package com.tapprentice.agent

/**
 * Recognises payment, banking and trading apps, payment pages inside other apps, and controls that pay. Pages are judged by
 * several signs together, because chats, news and app lists also mention UPI and cards.
 */
object PaymentGuard {

    fun isPaymentApp(packageName: String, label: String): Boolean =
        packageName in APPS || APP_HINTS.any { it in packageName.lowercase() } || APP_NAME.containsMatchIn(label)

    /** Banks and shops' payment pages on the web. [host] is the address alone, like "netbanking.hdfcbank.com". */
    fun isPaymentSite(host: String): Boolean = SITE.containsMatchIn(host) || host.split('.').any { APP_NAME.containsMatchIn(it) }

    fun isPaymentPage(elements: List<UiElement>): Boolean {
        val labels = elements.map { it.label.lowercase().trim() }
        val fields = elements.filter { it.editable }
        val writing = fields.any { !it.password && COMPOSER.containsMatchIn(it.label) }

        if (labels.any { PIN_TITLE.containsMatchIn(it) && it.length <= MAX_TITLE }) {
            val digits = elements.count { it.id > 0 && it.label.length == 1 && it.label[0].isDigit() }
            if (digits >= 5 || fields.any { it.isSecret } || fields.isEmpty()) return true
        }

        if (fields.any { CARD_CODE.containsMatchIn(it.words) }) return true
        if (fields.any { f -> CARD_PARTS.any { it.containsMatchIn(f.words) } } && CARD_PARTS.count { part -> labels.any(part::containsMatchIn) } >= 2) return true

        val pays = elements.any { it.id > 0 && PAY.matches(it.label.trim()) }
        val total = labels.any(TOTAL::matches)
        val methods = METHODS.count { method -> labels.any(method::containsMatchIn) }
        val brand = labels.any(BRAND::containsMatchIn)
        if (pays && (total || methods > 0)) return true
        if (writing) return false
        return (total && methods > 0 && (methods > 1 || brand)) || methods >= 3 || MONEY_HUB.count { hub -> labels.any(hub::matches) } >= 4
    }

    /** Pressing this pays, or leads to where money is moved. */
    fun isPaymentControl(e: UiElement): Boolean = e.label.trim().let { PAY.matches(it) || ENTRANCE.matches(it) }

    private const val MAX_TITLE = 60
    private const val AMOUNT = "(?:₹|rs\\.?|inr|\\$|€|£)\\s?[\\d,.]+"

    /** Checked against Google Play in December 2026, except the older ids marked below. */
    private val APPS = setOf(
        "com.phonepe.app", "com.phonepe.app.business", "com.google.android.apps.nbu.paisa.user", "com.google.android.apps.walletnfcrel",
        "net.one97.paytm", "com.paytm.business", "in.org.npci.upiapp", "com.dreamplug.androidapp", "com.dreamplug.kyoto.android", "com.mobikwik_new",
        "com.freecharge.android", "com.hdfcbank.payzapp", "money.super.payments", "com.popclub.android", "com.naviapp", "money.jupiter",
        "in.gokiwi.kiwitpap", "com.creditcard.onecard", "indwin.c3.shareapp", "com.samsung.android.spay", "com.bharatpe.app",
        "com.razorpay.payments.app", "org.altruist.BajajExperia", "com.sbi.lotusintouch", "com.sbi.upi", "com.ge.capital.konysbiapp",
        "com.hdfcbank.android.now", "com.hdfc.cbx", "com.hdfc.smarthub", "com.csam.icici.bank.imobile", "com.icicibank.pockets", "com.axis.mobile",
        "com.msf.kbank.mobile", "com.kotak811mobilebankingapp.instantsavingsupiscanandpayrecharge", "com.Version1", "com.pnbcorp.fn",
        "com.isg.mobile.creditcard.pnb", "com.bankofbaroda.bobworlddmb", "com.canarabank.mobility", "com.infrasoft.uboi", "com.ubi.vyombiz",
        "com.iexceed.ib.digitalbankingprod", "com.iexceed.ib.digitalcorpbankingprod", "com.indianbank.creditcard", "com.indusind.indie",
        "com.indusind.indiebiz", "com.mgs.induspsp", "com.idfcfirstbank.optimus", "com.idbibank.abhay_card", "com.rblbank.mobank", "com.fedmobile",
        "com.corporatefedmobile", "com.ausmallfinancebank.amb", "com.au.mrct", "com.boi.ua.android", "com.centralbank.retail.omni",
        "com.bom.lifestylebanking", "com.iob.iobconnect", "com.euronet.iobupi", "com.lcode.ucomobilebanking", "com.SIBMobile", "in.irisbyyes.app",
        "com.iexceed.appzillon.ippbMB", "com.paypal.android.p2pmobile", "com.venmo", "com.squareup.cash", "com.revolut.revolut",
        "com.transferwise.android",
        // Shares, funds and crypto, where a wrong tap also costs money.
        "com.zerodha.kite3", "com.zerodha.coin", "com.nextbillion.groww", "com.groww.clients", "in.upstox.app", "com.msf.angelmobile",
        "com.dhan.live", "com.dhanoptions.live", "com.dhansaarthi.app", "in.indwealth", "com.indmoney.indstocks", "com.fivepaisa.tradebetter",
        "com.icicidirect.idirectsuper", "com.kotak.neo", "com.cloudtradetech.sky", "com.hsl.investright", "com.msf.sbicap.securities", "com.sbi.mf",
        "com.mosl.mobile", "com.moamc.investorapp", "com.sharekhan.androidsharemobile", "com.sharekhan.investtiger", "com.axis.login",
        "com.axisdirect.invest", "com.axismf.investorapp", "com.fyers.trader", "com.paytmmoney", "com.sensibull.mobile",
        "com.tradingview.tradingviewapp", "com.oanda.fxtrade", "org.dayup.stocks.sg", "com.coindcx.btc", "com.coinswitch.kuber", "com.wrx.wazirx",
        "com.mudrexmobile", "com.deltaexchangeindia", "com.binance.dev", "com.binance.junior", "com.coinbase.android", "org.toshi", "com.bybit.app",
        "com.robinhood.gateway", "ag.jup.jupiter.android",
        // No longer on Google Play, but may still be installed.
        "com.snapwork.hdfc", "com.sbi.SBIFreedomPlus", "in.amazon.mShop.android.pay",
    )
    private val APP_HINTS = listOf("bank", ".upi", "wallet", "org.npci.")
    private val APP_NAME = Regex("\\b(?:bank|banking|upi|wallet|bhim|phonepe|paytm|gpay|payzapp|mobikwik|freecharge|paypal|zerodha|groww|upstox|robinhood|metatrader ?\\d?|webull)\\b|\\bpay$", RegexOption.IGNORE_CASE)

    private val SITE = Regex(
        "bank|wallet|(?:^|\\.)(?:pay|payments?|checkout|upi|secure|securegw)\\.|(?:^|\\.)(?:onlinesbi|sbi|razorpay|stripe|billdesk|ccavenue|payu|payubiz|cashfree|juspay|phonepe|paytm|paypal|venmo|wise|revolut|" +
            "cred|mobikwik|freecharge|zerodha|groww|upstox|angelone|dhan|fyers|binance|coinbase|coindcx|coinswitch|wazirx|bybit|robinhood|tradingview)\\.",
    )
    private val COMPOSER = Regex("\\b(?:message|reply|comment|write|chat)\\b", RegexOption.IGNORE_CASE)
    private val PIN_TITLE = Regex("^(?:please )?(?:enter|set|create|confirm|re-?enter|change|reset)\\b.*\\bupi[- ]?pin\\b")
    private val CARD_CODE = Regex("\\b(?:cvv|cvc)\\d?\\b")
    private val CARD_PARTS = listOf(
        Regex("\\bcard (?:number|no)\\b"), Regex("\\b(?:cvv|cvc|security code)\\b"),
        Regex("\\b(?:expiry|expiration|valid (?:thru|through|till|until))\\b|\\bmm ?/ ?yy"), Regex("\\b(?:name on (?:the )?card|card ?holder)"),
    )

    /** The whole label, so a sentence that contains "pay" does not count. */
    private val PAY = Regex(
        "(?:(?:proceed|continue|slide|swipe|tap) to pay(?:ment)?|(?:review|confirm|place (?:your )?order) (?:and|&) pay|make (?:a )?payment|pay)" +
            "(?: (?:now|securely|bill))?(?:[ :·|]*$AMOUNT)?(?: (?:now|securely))?(?: (?:with|using|via|by) .{2,40})?(?: [·|] .{1,60})?",
        RegexOption.IGNORE_CASE,
    )
    private val TOTAL = Regex(
        "(?:(?:order|grand|bill) total|(?:total )?(?:amount )?(?:to pay|payable)|total amount|(?:select|choose|change)?(?: an?| your)? ?payment (?:methods?|modes?|options?)|paying(?: to)?)" +
            "[ :·]*(?:$AMOUNT)?",
    )
    private val METHODS = listOf(
        Regex("^(?:(?:pay|add)(?: (?:with|by|using|via|new|a))? )?(?:credit|debit)(?:(?:/| / | or | & | and )debit)?(?: / atm)? cards?\\b"),
        Regex("^(?:(?:pay|add)(?: (?:with|by|using|via|new|a))? )?upi\\b"),
        Regex("^net ?banking\\b"), Regex("^(?:cash|pay) on delivery\\b"), Regex("^emi\\b"),
    )
    private val BRAND = Regex("^(?:(?:amazon|google|whatsapp|samsung) pay|phonepe|paytm|bhim)\\b")
    private val MONEY_HUB = listOf(
        Regex("scan(?: any| & pay| and pay)?(?: payment)? qr(?: code)?|scan (?:&|and) pay"), Regex("send money|to mobile(?: number)?|pay contacts?"),
        Regex("(?:check )?(?:bank )?balance"), Regex("self[- ]transfer|to self(?: account)?"), Regex("to bank(?: account| a/c)?|bank transfer"),
        Regex("upi lite(?: .*)?"), Regex("request money"),
    )
    private val ENTRANCE = Regex(
        "(?:amazon|google|whatsapp|samsung) pay|phonepe|paytm|bhim|upi(?: id| lite)?|(?:send|request|transfer|add) money|scan any qr(?: code)?|scan (?:&|and) pay|" +
            "(?:self|bank) transfer|check (?:bank )?balance",
        RegexOption.IGNORE_CASE,
    )
}
