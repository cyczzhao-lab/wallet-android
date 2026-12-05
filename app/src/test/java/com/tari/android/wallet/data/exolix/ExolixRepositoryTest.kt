package com.tari.android.wallet.data.exolix

import com.tari.android.wallet.data.sharedPrefs.CorePrefRepository
import com.tari.android.wallet.data.sharedPrefs.exolix.ExolixPrefRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.math.BigDecimal

class ExolixRepositoryTest {

    private val retrofit = mockk<ExolixRetrofitService>()
    private val corePrefRepository = mockk<CorePrefRepository>(relaxed = true)
    private val exolixPrefRepository = mockk<ExolixPrefRepository>(relaxed = true)
    private val repository = ExolixRepository(retrofit, corePrefRepository, exolixPrefRepository)

    private fun network(
        code: String,
        name: String = code,
        isDefault: Boolean = true,
        addressRegex: String? = null,
    ) = Exolix.Network(
        network = code,
        name = name,
        isDefault = isDefault,
        addressRegex = addressRegex,
    )

    private fun currency(
        code: String,
        name: String = code,
        notes: String = "",
        networks: List<Exolix.Network>? = listOf(network(code)),
    ) = Exolix.Currency(
        code = code,
        name = name,
        icon = "https://example.com/$code.png",
        notes = notes,
        networks = networks,
    )

    @Test
    fun `getTariCurrency selects exact XTM currency code and default network`() = runBlocking {
        val wrappedXtm = currency(
            code = "WXTM",
            name = "Wrapped Tari",
            networks = listOf(network("ETH", "Ethereum", isDefault = true)),
        )
        val nativeXtm = currency(
            code = "XTM",
            name = "Tari",
            networks = listOf(
                network("XTM-LEGACY", "Tari Legacy", isDefault = false),
                network("XTM", "Tari Mainnet", isDefault = true),
            ),
        )
        coEvery { retrofit.getCurrencies(search = "XTM", withNetworks = true) } returns Exolix.CurrenciesResponse(
            data = listOf(wrappedXtm, nativeXtm),
            count = 2,
        )

        val result = repository.getTariCurrency().getOrThrow()

        assertEquals("XTM", result.coin)
        assertEquals("XTM", result.networkName)
        assertFalse(result.selectable)
    }

    @Test
    fun `getRate handles 422 response with omitted nullable amounts without NPE`() = runBlocking {
        val errorBody = """{"message":"Amount is too small","minAmount":0.05}"""
            .toResponseBody("application/json".toMediaType())
        coEvery {
            retrofit.getRate(
                coinFrom = "BTC",
                networkFrom = "BTC",
                coinTo = "XTM",
                networkTo = "XTM",
                amount = "0.001",
                withdrawalAmount = null,
                rateType = Exolix.RateType.FLOATING,
            )
        } throws HttpException(Response.error<Exolix.Rate>(422, errorBody))

        val rate = repository.getRate(
            coinFrom = "BTC",
            networkFrom = "BTC",
            coinTo = "XTM",
            networkTo = "XTM",
            amount = "0.001",
            withdrawalAmount = null,
            rateType = Exolix.RateType.FLOATING,
        ).getOrThrow()

        assertEquals("Amount is too small", rate.message)
        assertEquals(BigDecimal("0.001"), rate.fromAmount)
        assertEquals(BigDecimal.ZERO, rate.toAmount)
        assertEquals(BigDecimal("0.05"), rate.minAmount)
        assertEquals(BigDecimal.ZERO, rate.maxAmount)
        assertEquals(BigDecimal.ZERO, rate.rate)
    }

    @Test
    fun `getRate propagates HttpException when 422 error body is empty`() = runBlocking {
        val emptyBody = "".toResponseBody("application/json".toMediaType())
        coEvery {
            retrofit.getRate(any(), any(), any(), any(), any(), any(), any())
        } throws HttpException(Response.error<Exolix.Rate>(422, emptyBody))

        val result = repository.getRate(
            coinFrom = "BTC",
            networkFrom = "BTC",
            coinTo = "XTM",
            networkTo = "XTM",
            amount = "0.001",
            rateType = Exolix.RateType.FLOATING,
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is HttpException)
    }

    @Test
    fun `CurrencyDto and Network preserve equals and hashCode contract`() {
        val dtoA = CurrencyDto(
            currency = currency("XTM", notes = "note-a"),
            network = network("XTM", name = "Mainnet", isDefault = true),
            selectable = false,
        )
        val dtoB = CurrencyDto(
            currency = currency("XTM", notes = "note-b"),
            network = network("XTM", name = "Tari Mainnet", isDefault = false),
            selectable = true,
        )

        assertEquals(dtoA.network, dtoB.network)
        assertEquals(dtoA.network.hashCode(), dtoB.network.hashCode())
        assertEquals(dtoA, dtoB)
        assertEquals(dtoA.hashCode(), dtoB.hashCode())
        assertTrue(hashSetOf(dtoA).contains(dtoB))
    }
}
