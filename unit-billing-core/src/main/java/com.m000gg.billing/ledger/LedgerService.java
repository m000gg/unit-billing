/*
 * Copyright 2026 Vladyslav Livandovskyi
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.m000gg.billing.ledger;

import com.m000gg.billing.identity.Admin;
import com.m000gg.billing.ledger.exception.ExchangeRateMismatchException;
import com.m000gg.billing.ledger.exception.InsufficientBalanceException;
import com.m000gg.billing.ledger.exception.InvalidRefundTargetException;
import com.m000gg.billing.ledger.exception.RefundExceedsOriginalChargeException;
import com.m000gg.billing.subscribers.ApplicationUser;
import com.m000gg.billing.subscribers.ApplicationUserRepository;
import com.m000gg.plugin.api.command.balance.ChargeRequest;
import com.m000gg.plugin.api.command.balance.ChargeResult;
import com.m000gg.plugin.api.command.balance.ChargeStatus;
import com.m000gg.plugin.api.command.balance.topup.TopUpRequest;
import com.m000gg.plugin.api.command.balance.topup.TopUpResult;
import com.m000gg.plugin.api.command.balance.topup.TopUpStatus;
import com.m000gg.plugin.api.event.BalanceChangeDirection;
import com.m000gg.plugin.api.event.BalanceChangeType;
import com.m000gg.plugin.api.event.BalanceChanged;
import jakarta.transaction.Transactional;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class LedgerService {

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private LedgerMapper ledgerMapper;

    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;

    @Autowired
    private ApplicationUserRepository applicationUserRepository;

    private void validateExchangeRate(BigDecimal amount, BigDecimal amountInBaseCurrency, BigDecimal exchangeRate) {
        BigDecimal halfCent = new BigDecimal("0.005");
        BigDecimal expectedAmount = amountInBaseCurrency.multiply(exchangeRate);
        BigDecimal tolerance = halfCent.multiply(exchangeRate).add(halfCent);
        if (expectedAmount.subtract(amount).abs().compareTo(tolerance) > 0) {
            throw new ExchangeRateMismatchException(amount, amountInBaseCurrency, exchangeRate, expectedAmount.setScale(2, RoundingMode.HALF_UP));
        }
    }

    private void applyLedgerAction(ApplicationUser user, LedgerEntry entry, BigDecimal amount, boolean isAddition){
        user.setBalance(calculateNewBalance(user.getBalance(), amount, isAddition));
        ledgerEntryRepository.save(entry);
        applicationUserRepository.save(user);

        BalanceChangeDirection balanceChangeDirection = isAddition
                ? BalanceChangeDirection.INCREASE
                : BalanceChangeDirection.DECREASE;

        BalanceChangeType balanceChangeType = ledgerMapper.createBalanceChangeTypeFromLedgerEntryType(entry.getType());
        BalanceChanged balanceChanged = new BalanceChanged(entry.getId(),
                user.getId(),
                balanceChangeType,
                balanceChangeDirection,
                entry.getAmount(),
                entry.getUserCurrency(),
                user.getBalance(),
                entry.getCreatedAt(),
                entry.getDescription());
        eventPublisher.publishEvent(balanceChanged);

    }

    private BigDecimal calculateNewBalance(BigDecimal currentBalance, BigDecimal delta, boolean isAddition) {
        BigDecimal result = isAddition ? currentBalance.add(delta) : currentBalance.subtract(delta);
        return result.setScale(2, RoundingMode.HALF_UP);
    }

    @Transactional
    public void applyTopUp(TopUpRequestDto topUpRequestDto, ApplicationUser user, Admin currentAdmin) {
        validateExchangeRate(topUpRequestDto.getAmount(), topUpRequestDto.getAmountInBaseCurrency(), topUpRequestDto.getExchangeRate());
        LedgerEntry entry = ledgerMapper.createLedgerEntryFromTopUpRequestDto(topUpRequestDto, user.getId(), currentAdmin.getId());
        applyLedgerAction(user, entry, topUpRequestDto.getAmount(), true);
    }

    @Transactional
    public void issueBill(@Valid BillRequestDto billRequestDto, ApplicationUser user, Admin currentAdmin) {
        validateExchangeRate(billRequestDto.getAmount(), billRequestDto.getAmountInBaseCurrency(), billRequestDto.getExchangeRate());

        if (billRequestDto.getAmount().compareTo(user.getBalance()) > 0) {
            throw new InsufficientBalanceException(user.getId(), billRequestDto.getAmount(), user.getBalance());
        }
        LedgerEntry entry = ledgerMapper.createLedgerEntryFromBillRequestDto(billRequestDto, user.getId(), currentAdmin.getId());
        applyLedgerAction(user, entry, billRequestDto.getAmount(), false);
    }

    @Transactional
    public void applyCorrection(CorrectionRequestDto correctionRequestDto, ApplicationUser user, Admin currentAdmin) {
        validateExchangeRate(correctionRequestDto.getAmount(), correctionRequestDto.getAmountInBaseCurrency(), correctionRequestDto.getExchangeRate());
        CorrectionDirection correctionDirection = correctionRequestDto.getDirection();
        if (correctionDirection == CorrectionDirection.DECREASE && correctionRequestDto.getAmount().compareTo(user.getBalance()) > 0) {
            throw new InsufficientBalanceException(user.getId(), correctionRequestDto.getAmount(), user.getBalance());
        }
        LedgerEntry entry = ledgerMapper.createLedgerEntryFromCorrectionRequestDto(correctionRequestDto, user.getId(), currentAdmin.getId());
        boolean isAddition = (correctionDirection == CorrectionDirection.INCREASE);
        applyLedgerAction(user, entry, correctionRequestDto.getAmount(), isAddition);
    }

    @Transactional
    public void applyRefund(RefundRequestDto refundRequestDto, ApplicationUser user, Admin currentAdmin) {
        LedgerEntry originalChargeLedger = ledgerEntryRepository.findById(refundRequestDto.getOriginalEntryId())
                .orElseThrow(() -> new InvalidRefundTargetException(refundRequestDto.getOriginalEntryId()));
        boolean alreadyRefunded = ledgerEntryRepository.existsByOriginalEntryIdAndType(
                originalChargeLedger.getId(), EntryType.REFUND);
        if (originalChargeLedger.getType() != EntryType.CHARGE
                || !originalChargeLedger.getSubscriberId().equals(user.getId()) || alreadyRefunded) {
            throw new InvalidRefundTargetException(refundRequestDto.getOriginalEntryId());
        }
        // Refund is denominated in base currency: limit is checked against the original base amount,
        // the exchange rate of the refund may differ from the charge.
        BigDecimal refundBase = refundRequestDto.getAmountInBaseCurrency().setScale(2, RoundingMode.HALF_UP);
        if (refundBase.compareTo(originalChargeLedger.getAmountInBaseCurrency()) > 0) {
            throw new RefundExceedsOriginalChargeException(
                    originalChargeLedger.getId(), refundBase, originalChargeLedger.getAmountInBaseCurrency());
        }

        validateExchangeRate(refundRequestDto.getAmount(), refundRequestDto.getAmountInBaseCurrency(), refundRequestDto.getExchangeRate());
        LedgerEntry entry = ledgerMapper.createLedgerEntryFromRefundRequestDto(refundRequestDto, user.getId(), currentAdmin.getId());
        applyLedgerAction(user, entry, refundRequestDto.getAmount(), true);
    }

    public List<LedgerEntry> findRefundableCharges(UUID userId) {
        return ledgerEntryRepository.findRefundableCharges(userId);
    }

    public List<LedgerEntryUserViewModel> getUserLedgerEntryInformation(ApplicationUser applicationUser) {
        UUID userId = applicationUser.getId();
        List<LedgerEntry> ledgerEntries = ledgerEntryRepository.findBySubscriberIdOrderByCreatedAtDesc(userId);
        return ledgerMapper.createLedgerEntryViewModelsFromLedgerEntries(ledgerEntries);
    }

    public List<LedgerEntryUserViewModel> getUserLastFiveLedgerEntries(ApplicationUser applicationUser) {
        UUID userId = applicationUser.getId();
        List<LedgerEntry> ledgerEntries = ledgerEntryRepository.findTop5BySubscriberIdOrderByCreatedAtDesc(userId);
        return ledgerMapper.createLedgerEntryViewModelsFromLedgerEntries(ledgerEntries);
    }

    public Page<LedgerEntryUserViewModel> search(UUID subscriberId, String search, EntryType type, Instant dateFrom, Instant dateTo, Pageable pageable) {
        Page<LedgerEntry> page = ledgerEntryRepository.search(subscriberId, search, type, dateFrom, dateTo, pageable);
        return page.map(ledgerMapper::createLedgerEntryUserViewModelFromLedgerEntry);
    }

    public List<LedgerEntryAdminViewModel> getUserLastFiveLedgerEntriesForAdmin(ApplicationUser user) {
        UUID userId = user.getId();
        List<LedgerEntry> ledgerEntries = ledgerEntryRepository.findTop5BySubscriberIdOrderByCreatedAtDesc(userId);
        return ledgerMapper.createLedgerEntryAdminViewModelsFromLedgerEntries(ledgerEntries);
    }

    public Page<LedgerEntryAdminViewModel> searchForAdmin(UUID subscriberId, String search, EntryType type, Instant dateFrom, Instant dateTo, Pageable pageable) {
        Page<LedgerEntry> page = ledgerEntryRepository.search(subscriberId, search, type, dateFrom, dateTo, pageable);

        Set<UUID> refundableChargeIds = ledgerEntryRepository.findRefundableCharges(subscriberId).stream()
                .map(LedgerEntry::getId)
                .collect(Collectors.toSet());

        return page.map(entry -> ledgerMapper.createLedgerEntryAdminViewModelFromLedgerEntry(
                entry,
                refundableChargeIds.contains(entry.getId())
        ));
    }

    /**
     * Checks whether a plugin charge with the same idempotency key already exists.
     */
    public Optional<ChargeResult> findExistingPluginCharge(ChargeRequest request) {
        Optional<LedgerEntry> existing = ledgerEntryRepository.findByIdempotencyKey(request.idempotencyKey());
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        LedgerEntry entry = existing.get();
        if (entry.getType() != EntryType.CHARGE
                || entry.getSource() != EntrySource.PLUGIN
                || !entry.getSubscriberId().equals(request.subscriberId())
                || entry.getAmountInBaseCurrency().compareTo(request.amount()) != 0) {
            throw new IllegalArgumentException(
                    "Idempotency key reused with different operation, subscriber, or amount");
        }
        return Optional.of(new ChargeResult(
                ChargeStatus.SUCCESS,
                entry.getId(),
                entry.getAmount(),
                entry.getUserCurrency(),
                entry.getExchangeRate()
        ));
    }

    /**
     * Charges a subscriber on behalf of a plugin using a pre-resolved exchange rate.
     * Runs in its own transaction, which is committed when the method returns.
     * Insufficient funds is a regular outcome, not an exception.
     */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public ChargeResult chargeForPlugin(ChargeRequest request, String expectedUserCurrency, String baseCurrency, BigDecimal exchangeRate, String exchangeRateSource) {
        ApplicationUser user = applicationUserRepository.findByIdForUpdate(request.subscriberId())
                .orElseThrow(() -> new IllegalArgumentException("Unknown subscriber: " + request.subscriberId()));

        Optional<ChargeResult> existing = findExistingPluginCharge(request);
        if (existing.isPresent()) {
            return existing.get();
        }

        if (!user.getUserCurrency().equalsIgnoreCase(expectedUserCurrency)) {
            throw new IllegalStateException("Subscriber currency changed concurrently for " + request.subscriberId());
        }

        BigDecimal amountInUserCurrency = request.amount()
                .multiply(exchangeRate)
                .setScale(2, RoundingMode.HALF_UP);
        if (amountInUserCurrency.signum() <= 0) {
            throw new IllegalArgumentException("Converted charge amount must be greater than zero");
        }

        if (amountInUserCurrency.compareTo(user.getBalance()) > 0) {
            return new ChargeResult(ChargeStatus.INSUFFICIENT_FUNDS, null);
        }

        LedgerEntry entry = ledgerMapper.createLedgerEntryFromChargeRequest(request, user.getUserCurrency(), baseCurrency, amountInUserCurrency, exchangeRate, exchangeRateSource);
        applyLedgerAction(user, entry, amountInUserCurrency, false);
        return new ChargeResult(ChargeStatus.SUCCESS, entry.getId(), entry.getAmount(), entry.getUserCurrency(), entry.getExchangeRate());
    }



    /**
     * Finds an existing plugin top-up based on the idempotency key.
     *
     * @param request the top-up request
     * @return the existing top-up result, or empty if none exists
     */
    public Optional<TopUpResult> findExistingPluginTopUp(TopUpRequest request) {
        Optional<LedgerEntry> existing = ledgerEntryRepository.findByIdempotencyKey(request.idempotencyKey());
        if (existing.isEmpty()) {
            return Optional.empty();
        }
        LedgerEntry entry = existing.get();
        if (entry.getType() != EntryType.PAYMENT
                || entry.getSource() != EntrySource.PLUGIN
                || !entry.getSubscriberId().equals(request.subscriberId())
                || entry.getAmount().compareTo(request.amount()) != 0
                || !entry.getUserCurrency().equalsIgnoreCase(request.currency())) {
            throw new IllegalArgumentException(
                    "Idempotency key reused with different operation, subscriber, amount, or currency");
        }
        return Optional.of(new TopUpResult(TopUpStatus.SUCCESS, entry.getId(), entry.getAmount(), entry.getUserCurrency(), entry.getExchangeRate()));
    }

    /**
     * Performs a top-up operation for a plugin.
     *
     * @param request the top-up request
     * @param expectedUserCurrency the expected user currency
     * @param baseCurrency the base currency
     * @param exchangeRate the exchange rate
     * @param exchangeRateSource the exchange rate source
     * @return the top-up result
     */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public TopUpResult topUpForPlugin(TopUpRequest request, String expectedUserCurrency, String baseCurrency, BigDecimal exchangeRate, String exchangeRateSource) {
        if (exchangeRate == null || exchangeRate.signum() <= 0) {
            throw new IllegalArgumentException("Exchange rate must be positive");
        }
        ApplicationUser user = applicationUserRepository.findByIdForUpdate(request.subscriberId())
                .orElseThrow(() -> new IllegalArgumentException("Unknown subscriber: " + request.subscriberId()));

        Optional<TopUpResult> existing = findExistingPluginTopUp(request);
        if (existing.isPresent()) {
            return existing.get();
        }

        if (!user.getUserCurrency().equalsIgnoreCase(expectedUserCurrency)) {
            throw new IllegalStateException("Subscriber currency changed concurrently for " + request.subscriberId());
        }
        if (!user.getUserCurrency().equalsIgnoreCase(request.currency())) {
            throw new IllegalArgumentException(
                    "Top-up currency " + request.currency()
                            + " does not match subscriber currency " + user.getUserCurrency());
        }

        BigDecimal amountInBaseCurrency = user.getUserCurrency().equalsIgnoreCase(baseCurrency)
                ? request.amount()
                : request.amount().divide(exchangeRate, 4, RoundingMode.HALF_UP);

        LedgerEntry entry = ledgerMapper.createLedgerEntryFromTopUpRequest(request, user.getUserCurrency(), baseCurrency, request.amount(),
                amountInBaseCurrency, exchangeRate, exchangeRateSource);
        applyLedgerAction(user, entry, request.amount(), true);

        return new TopUpResult(TopUpStatus.SUCCESS, entry.getId(),
                entry.getAmount(), entry.getUserCurrency(), entry.getExchangeRate());
    }


}
