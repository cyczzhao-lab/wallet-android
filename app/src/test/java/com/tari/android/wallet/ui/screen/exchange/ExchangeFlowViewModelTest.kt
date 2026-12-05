package com.tari.android.wallet.ui.screen.exchange

import android.annotation.SuppressLint
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.lifecycle.SavedStateHandle
import com.tari.android.wallet.application.TariNavigator
import com.tari.android.wallet.application.walletManager.WalletManager
import com.tari.android.wallet.data.BalanceStateHandler
import com.tari.android.wallet.data.exolix.CurrencyDto
import com.tari.android.wallet.data.exolix.ExchangeDirection
import com.tari.android.wallet.data.exolix.ExchangeRequestData
import com.tari.android.wallet.data.exolix.Exolix
import com.tari.android.wallet.data.exolix.ExolixRepository
import com.tari.android.wallet.data.exolix.ExolixRetrofitService
import com.tari.android.wallet.data.network.NetworkConnectionStateHandler
import com.tari.android.wallet.data.sharedPrefs.CorePrefRepository
import com.tari.android.wallet.data.sharedPrefs.exolix.ExolixPrefRepository
import com.tari.android.wallet.di.ApplicationComponent
import com.tari.android.wallet.di.DiContainer
import com.tari.android.wallet.ffi.FFIWallet
import com.tari.android.wallet.model.BalanceInfo
import com.tari.android.wallet.model.MicroTari
import com.tari.android.wallet.ui.common.CommonViewModel
import com.tari.android.wallet.ui.screen.exchange.review.ExchangeReviewFragment
import com.tari.android.wallet.ui.screen.exchange.review.ExchangeReviewViewModel
import com.tari.android.wallet.ui.screen.exchange.selectCurrency.SelectCurrencyViewModel
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.coroutines.CoroutineContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.math.BigDecimal
import java.math.BigInteger

@SuppressLint("RestrictedApi")
class ExchangeFlowViewModelTest {

    private val retrofit = mockk<ExolixRetrofitService>()
    private val corePrefRepository = mockk<CorePrefRepository>(relaxed = true)
    private val exolixPrefRepository = mockk<ExolixPrefRepository>(relaxed = true)
    private val exolixRepository = ExolixRepository(retrofit, corePrefRepository, exolixPrefRepository)

    private val balanceFlow = MutableStateFlow(
        BalanceInfo(
            availableBalance = MicroTari(BigInteger.valueOf(500_000_000L)),
            pendingIncomingBalance = MicroTari(BigInteger.ZERO),
            pendingOutgoingBalance = MicroTari(BigInteger.ZERO),
            timeLockedBalance = MicroTari(BigInteger.ZERO),
        )
    )
    private val balanceStateHandler = mockk<BalanceStateHandler>(relaxed = true) {
        every { balanceState } returns balanceFlow
    }
    private val ffiWallet = mockk<FFIWallet>(relaxed = true)
    private val walletManager = mockk<WalletManager>(relaxed = true) {
        every { requireWalletInstance } returns ffiWallet
    }
    private val navigator = mockk<TariNavigator>(relaxed = true)
    private val networkConnection = mockk<NetworkConnectionStateHandler>(relaxed = true)

    private val createdViewModels = mutableListOf<CommonViewModel>()

    private object ImmediateMainDispatcher : MainCoroutineDispatcher() {
        override val immediate: MainCoroutineDispatcher
            get() = this

        override fun isDispatchNeeded(context: CoroutineContext): Boolean = false

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            block.run()
        }
    }

    @Before
    fun setUp() {
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
            override fun postToMainThread(runnable: Runnable) = runnable.run()
            override fun isMainThread(): Boolean = true
        })

        mockkStatic(Dispatchers::class)
        every { Dispatchers.Main } returns ImmediateMainDispatcher
        every { Dispatchers.IO } returns Dispatchers.Unconfined

        DiContainer.appComponent = mockk<ApplicationComponent>(relaxed = true) {
            every { inject(any<CommonViewModel>()) } answers {
                val vm = firstArg<CommonViewModel>()
                vm.permissionManager = mockk(relaxed = true)
                vm.resourceManager = mockk(relaxed = true)
                vm.networkRepository = mockk(relaxed = true)
                vm.tariSettingsSharedRepository = mockk(relaxed = true)
                vm.tariNavigator = navigator
                vm.sharedPrefsRepository = corePrefRepository
                vm.securityPrefRepository = mockk(relaxed = true)
                vm.walletManager = walletManager
                vm.dialogManager = mockk(relaxed = true)
                vm.deeplinkManager = mockk(relaxed = true)
            }
            every { inject(any<ExchangeViewModel>()) } answers {
                val vm = firstArg<ExchangeViewModel>()
                vm.exolixRepository = exolixRepository
                vm.balanceStateHandler = balanceStateHandler
            }
            every { inject(any<SelectCurrencyViewModel>()) } answers {
                val vm = firstArg<SelectCurrencyViewModel>()
                vm.exolixRepository = exolixRepository
            }
            every { inject(any<ExchangeReviewViewModel>()) } answers {
                val vm = firstArg<ExchangeReviewViewModel>()
                vm.exolixRepository = exolixRepository
                vm.networkConnection = networkConnection
            }
        }
    }

    @After
    fun tearDown() {
        createdViewModels.forEach { vm ->
            runCatching {
                val clearMethod = androidx.lifecycle.ViewModel::class.java.getDeclaredMethod("clear")
                clearMethod.isAccessible = true
                clearMethod.invoke(vm)
            }
        }
        createdViewModels.clear()
        unmockkStatic(Dispatchers::class)
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    private fun <T : CommonViewModel> track(vm: T): T = vm.also { createdViewModels.add(it) }

    private fun network(
        code: String,
        isDefault: Boolean = true,
        addressRegex: String? = null,
    ) = Exolix.Network(
        network = code,
        name = code,
        isDefault = isDefault,
        addressRegex = addressRegex,
    )

    private fun currency(
        code: String,
        networks: List<Exolix.Network>? = listOf(network(code)),
    ) = Exolix.Currency(
        code = code,
        name = code,
        icon = "",
        notes = "",
        networks = networks,
    )

    private fun currencyDto(
        code: String,
        addressRegex: String? = null,
        selectable: Boolean = true,
    ): CurrencyDto {
        val net = network(code, addressRegex = addressRegex)
        return CurrencyDto(currency = currency(code, listOf(net)), network = net, selectable = selectable)
    }

    @Test
    fun `clearing send amount after quote clears stale receive amount and disables exchange button`() {
        val btc = currency("BTC")
        val xtm = currency("XTM")
        coEvery { retrofit.getCurrencies(search = "XTM", withNetworks = true) } returns Exolix.CurrenciesResponse(listOf(xtm), 1)
        coEvery { retrofit.getCurrencies(page = 1, size = 1, search = null, withNetworks = true) } returns Exolix.CurrenciesResponse(listOf(btc), 1)
        coEvery {
            retrofit.getRate(
                coinFrom = "BTC",
                networkFrom = "BTC",
                coinTo = "XTM",
                networkTo = "XTM",
                amount = "0.1",
                withdrawalAmount = null,
                rateType = Exolix.RateType.FLOATING,
            )
        } returns Exolix.Rate(
            fromAmount = BigDecimal("0.1"),
            toAmount = BigDecimal("250"),
            rate = BigDecimal("2500"),
            minAmount = BigDecimal("0.01"),
            maxAmount = BigDecimal("10"),
        )

        val viewModel = track(ExchangeViewModel())
        assertEquals("250", viewModel.uiState.value.receiveAmountValue)
        assertTrue(viewModel.uiState.value.exchangeButtonEnabled)

        viewModel.onAmountChanged("")

        assertEquals("", viewModel.uiState.value.receiveAmountValue)
        assertFalse(viewModel.uiState.value.exchangeButtonEnabled)
    }

    @Test
    fun `exchangeButtonEnabled requires a valid non-error quote`() {
        val btcDto = currencyDto("BTC")
        val xtmDto = currencyDto("XTM", selectable = false)
        val balance = MicroTari(BigInteger.valueOf(100_000_000L))

        val unquotedState = ExchangeViewModel.UiState(
            availableBalance = balance,
            amountValue = "1",
            receiveAmountValue = "2500",
            selectedCurrency = btcDto,
            tariCurrency = xtmDto,
            rate = null,
            rateLoading = false,
        )
        assertFalse(unquotedState.exchangeButtonEnabled)

        val errorRateState = unquotedState.copy(
            rate = Exolix.Rate(
                fromAmount = BigDecimal("1"),
                toAmount = BigDecimal("0"),
                rate = BigDecimal.ZERO,
                message = "Pair is temporarily unavailable",
                minAmount = BigDecimal("0.01"),
                maxAmount = BigDecimal("100"),
            ),
        )
        assertFalse(errorRateState.exchangeButtonEnabled)

        val validRateState = unquotedState.copy(
            rate = Exolix.Rate(
                fromAmount = BigDecimal("1"),
                toAmount = BigDecimal("2500"),
                rate = BigDecimal("2500"),
                message = null,
                minAmount = BigDecimal("0.01"),
                maxAmount = BigDecimal("100"),
            ),
        )
        assertTrue(validRateState.exchangeButtonEnabled)
    }

    @Test
    fun `destinationAddressError ignores blank regex and guards malformed regex`() {
        val xtmDto = currencyDto("XTM", selectable = false)
        val validRate = Exolix.Rate(
            fromAmount = BigDecimal("10"),
            toAmount = BigDecimal("0.05"),
            rate = BigDecimal("0.005"),
            minAmount = BigDecimal("1"),
            maxAmount = BigDecimal("1000"),
        )
        val balance = MicroTari(BigInteger.valueOf(500_000_000L))

        val blankRegexState = ExchangeViewModel.UiState(
            availableBalance = balance,
            amountValue = "10",
            receiveAmountValue = "0.05",
            selectedCurrency = currencyDto("ETH", addressRegex = ""),
            tariCurrency = xtmDto,
            exchangeDirection = ExchangeDirection.SELL_TARI,
            destinationAddress = "0x" + "ab".repeat(20),
            rate = validRate,
        )
        assertFalse(blankRegexState.destinationAddressError)
        assertTrue(blankRegexState.exchangeButtonEnabled)

        val brokenRegexState = blankRegexState.copy(
            selectedCurrency = currencyDto("ETH", addressRegex = "[unclosed"),
        )
        assertFalse(brokenRegexState.destinationAddressError)

        val enforcedRegexState = blankRegexState.copy(
            selectedCurrency = currencyDto("ETH", addressRegex = "^0x[0-9a-fA-F]{40}$"),
            destinationAddress = "not_an_eth_address",
        )
        assertTrue(enforcedRegexState.destinationAddressError)
        assertFalse(enforcedRegexState.exchangeButtonEnabled)
    }

    @Test
    fun `SelectCurrencyViewModel allows null preselected currency and paginates by currency count`() {
        val usdt = currency(
            code = "USDT",
            networks = listOf(network("ERC20", isDefault = true), network("TRC20", isDefault = false), network("SOL", isDefault = false)),
        )
        val usdc = currency(
            code = "USDC",
            networks = listOf(network("ERC20", isDefault = true), network("SOL", isDefault = false), network("ARB", isDefault = false)),
        )
        val orphan = currency(code = "ORPHAN", networks = emptyList())

        val requestedPages = mutableListOf<Int>()
        coEvery { retrofit.getCurrencies(page = 1, size = 50, search = "", withNetworks = true) } answers {
            requestedPages.add(1)
            Exolix.CurrenciesResponse(
                data = listOf(usdt, usdc),
                count = 3,
            )
        }
        coEvery { retrofit.getCurrencies(page = 2, size = 50, search = "", withNetworks = true) } answers {
            requestedPages.add(2)
            Exolix.CurrenciesResponse(
                data = listOf(orphan),
                count = 3,
            )
        }
        coEvery { retrofit.getCurrencies(page = 3, size = 50, search = any(), withNetworks = true) } answers {
            requestedPages.add(3)
            Exolix.CurrenciesResponse(data = emptyList(), count = 3)
        }

        val viewModel = track(SelectCurrencyViewModel(SavedStateHandle()))

        assertNull(viewModel.uiState.value.selectedCurrency)
        assertEquals(6, viewModel.uiState.value.currencies.size)
        assertTrue(viewModel.uiState.value.hasMorePages)

        viewModel.onLoadMoreCurrencies()

        assertEquals(6, viewModel.uiState.value.currencies.size)
        assertFalse(viewModel.uiState.value.hasMorePages)

        viewModel.onLoadMoreCurrencies()
        assertEquals(listOf(1, 2), requestedPages)
    }

    @Test
    fun `ExchangeReviewViewModel preserves created transaction when fee estimation throws`() {
        val ethDto = currencyDto("ETH")
        val xtmDto = currencyDto("XTM", selectable = false)
        val request = ExchangeRequestData(
            selectedCurrency = ethDto,
            tariCurrency = xtmDto,
            selectedAddress = "0x" + "ab".repeat(20),
            amount = BigDecimal("25"),
            rateType = Exolix.RateType.FLOATING,
            direction = ExchangeDirection.SELL_TARI,
        )
        val createdTx = Exolix.Transaction(
            id = "exolix-tx-42",
            amount = BigDecimal("25"),
            amountTo = BigDecimal("0.01"),
            coinFrom = Exolix.CoinInfo("XTM", "Tari", "XTM", "Tari", icon = ""),
            coinTo = Exolix.CoinInfo("ETH", "Ethereum", "ETH", "Ethereum", icon = ""),
            createdAt = "2026-01-01T00:00:00Z",
            depositAddress = "deposit-addr",
            withdrawalAddress = "0x" + "ab".repeat(20),
            rate = BigDecimal("0.0004"),
            rateType = Exolix.RateType.FLOATING,
            status = Exolix.TransactionStatus.WAIT,
        )
        coEvery { retrofit.createExchange(any()) } returns createdTx
        every { ffiWallet.estimateTxFee(any()) } throws RuntimeException("Fee estimation unavailable")

        val savedState = SavedStateHandle(mapOf(ExchangeReviewFragment.ARG_REQUEST to request))
        val viewModel = track(ExchangeReviewViewModel(savedState))

        assertFalse(viewModel.uiState.value.creatingExchange)
        assertEquals("exolix-tx-42", viewModel.uiState.value.transaction?.id)
        assertNull(viewModel.uiState.value.fee)

        viewModel.cancelTransaction()
        verify(exactly = 1) { exolixPrefRepository.removeTransaction("exolix-tx-42") }
    }
}
