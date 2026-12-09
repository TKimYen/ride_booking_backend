package com.ridebooking.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ridebooking.booking.dto.BookingResponse;
import com.ridebooking.booking.dto.HoldSeatsRequest;
import com.ridebooking.booking.dto.InternalPaymentView;
import com.ridebooking.booking.dto.InternalPendingPaymentRequest;
import com.ridebooking.booking.dto.InternalSettlePaymentRequest;
import com.ridebooking.booking.dto.InternalSettlePaymentResult.Outcome;
import com.ridebooking.booking.entity.Booking;
import com.ridebooking.booking.entity.BusCompany;
import com.ridebooking.booking.entity.Location;
import com.ridebooking.booking.entity.Payment;
import com.ridebooking.booking.entity.Promotion;
import com.ridebooking.booking.entity.Route;
import com.ridebooking.booking.entity.Trip;
import com.ridebooking.booking.entity.TripSeat;
import com.ridebooking.booking.enums.BookingStatus;
import com.ridebooking.booking.enums.BusType;
import com.ridebooking.booking.enums.DiscountType;
import com.ridebooking.booking.enums.PaymentGateway;
import com.ridebooking.booking.enums.PaymentStatus;
import com.ridebooking.booking.enums.SeatStatus;
import com.ridebooking.booking.enums.TripStatus;
import com.ridebooking.booking.exception.ConflictException;
import com.ridebooking.booking.exception.ResourceNotFoundException;
import com.ridebooking.booking.repository.BookingDetailRepository;
import com.ridebooking.booking.repository.BookingRepository;
import com.ridebooking.booking.repository.BusCompanyRepository;
import com.ridebooking.booking.repository.LocationRepository;
import com.ridebooking.booking.repository.PaymentRepository;
import com.ridebooking.booking.repository.PromotionRepository;
import com.ridebooking.booking.repository.RouteRepository;
import com.ridebooking.booking.repository.TripRepository;
import com.ridebooking.booking.repository.TripSeatRepository;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

/**
 * Chốt giao dịch cổng ngoài (VNPay IPN) ở booking-service, chạy thật trên H2:
 * tạo PENDING, thành công dùng chung luồng Stripe (PAID, ghế BOOKED, tăng lượt khuyến
 * mãi), gọi lặp chỉ xác nhận một lần, số tiền sai bị từ chối, thất bại giữ đơn PENDING.
 */
@SpringBootTest
@Transactional
class GatewayPaymentSettleTest {

    private static final int USER = 101;

    @Autowired private BookingService bookingService;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private BookingDetailRepository bookingDetailRepository;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private TripRepository tripRepository;
    @Autowired private TripSeatRepository tripSeatRepository;
    @Autowired private RouteRepository routeRepository;
    @Autowired private BusCompanyRepository busCompanyRepository;
    @Autowired private LocationRepository locationRepository;
    @Autowired private SeatGenerator seatGenerator;

    private Trip trip;

    @BeforeEach
    void setUp() {
        paymentRepository.deleteAll();
        bookingDetailRepository.deleteAll();
        bookingRepository.deleteAll();
        promotionRepository.deleteAll();
        tripSeatRepository.deleteAll();
        tripRepository.deleteAll();
        routeRepository.deleteAll();
        busCompanyRepository.deleteAll();
        locationRepository.deleteAll();

        Location from = locationRepository.save(location("Hà Nội", "ha-noi"));
        Location to = locationRepository.save(location("Sa Pa", "sa-pa"));
        BusCompany company = new BusCompany();
        company.setName("Nhà xe test");
        company = busCompanyRepository.save(company);
        Route route = new Route();
        route.setName("Hà Nội - Sa Pa");
        route.setOrigin(from);
        route.setDestination(to);
        route.setDistanceKm(new BigDecimal("465"));
        route.setDurationMinutes(510);
        route = routeRepository.save(route);

        trip = new Trip();
        trip.setRoute(route);
        trip.setCompany(company);
        trip.setBusType(BusType.LIMOUSINE_29);
        trip.setDepartureTime(LocalDateTime.now().plusDays(3));
        trip.setArrivalTime(LocalDateTime.now().plusDays(3).plusHours(8));
        trip.setBasePrice(new BigDecimal("500000"));
        trip.setStatus(TripStatus.ACTIVE);
        trip = tripRepository.saveAndFlush(trip);
        tripSeatRepository.saveAll(seatGenerator.generate(trip));
    }

    @Test
    @DisplayName("Tạo PENDING: số tiền lấy từ đơn, đơn vẫn PENDING")
    void createPendingUsesBookingAmount() {
        BookingResponse held = hold(null);

        InternalPaymentView view = bookingService.createPendingPayment(held.id(),
                new InternalPendingPaymentRequest("VNPAY", "REF_1"));

        assertThat(view.status()).isEqualTo("PENDING");
        assertThat(view.amount()).isEqualByComparingTo(held.totalPrice());
        assertThat(view.bookingCode()).isEqualTo(held.bookingCode());
        assertThat(bookingRepository.findById(held.id()).orElseThrow().getStatus()).isEqualTo(BookingStatus.PENDING);
    }

    @Test
    @DisplayName("Không tạo PENDING cho đơn đã thanh toán; không trùng mã tham chiếu")
    void createPendingRejectsPaidOrDuplicate() {
        BookingResponse held = hold(null);
        bookingService.createPendingPayment(held.id(), new InternalPendingPaymentRequest("VNPAY", "REF_1"));

        assertThatThrownBy(() -> bookingService.createPendingPayment(held.id(),
                new InternalPendingPaymentRequest("VNPAY", "REF_1")))
                .isInstanceOf(ConflictException.class);

        bookingService.settleGatewayPayment(success("REF_1", held.totalPrice()));
        assertThatThrownBy(() -> bookingService.createPendingPayment(held.id(),
                new InternalPendingPaymentRequest("VNPAY", "REF_2")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    @DisplayName("IPN thành công: đơn PAID, ghế BOOKED, giao dịch SUCCESS kèm mã VNPay, tăng lượt khuyến mãi")
    void settleSuccessConfirmsLikeStripe() {
        Promotion promo = promotion("GIAM50");
        BookingResponse held = hold("GIAM50");
        bookingService.createPendingPayment(held.id(), new InternalPendingPaymentRequest("VNPAY", "REF_1"));

        var result = bookingService.settleGatewayPayment(success("REF_1", held.totalPrice()));

        assertThat(result.outcome()).isEqualTo(Outcome.CONFIRMED);
        assertThat(result.bookingStatus()).isEqualTo("PAID");
        Booking booking = bookingRepository.findById(held.id()).orElseThrow();
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PAID);
        assertThat(seatStatusOf(held)).containsOnly(SeatStatus.BOOKED);
        Payment payment = paymentRepository.findByPaymentGatewayAndTransactionNo(PaymentGateway.VNPAY, "REF_1")
                .orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(payment.getGatewayTransactionNo()).isEqualTo("14000001");
        assertThat(payment.getBankCode()).isEqualTo("NCB");
        assertThat(payment.getPaidAt()).isEqualTo(LocalDateTime.of(2026, 12, 9, 10, 3, 15));
        assertThat(promotionRepository.findById(promo.getId()).orElseThrow().getUsedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("IPN gọi 2 lần: lần 2 ALREADY_PROCESSED, không tăng lượt khuyến mãi hay tạo giao dịch thứ hai")
    void settleTwiceConfirmsOnce() {
        Promotion promo = promotion("GIAM50");
        BookingResponse held = hold("GIAM50");
        bookingService.createPendingPayment(held.id(), new InternalPendingPaymentRequest("VNPAY", "REF_1"));

        assertThat(bookingService.settleGatewayPayment(success("REF_1", held.totalPrice())).outcome())
                .isEqualTo(Outcome.CONFIRMED);
        assertThat(bookingService.settleGatewayPayment(success("REF_1", held.totalPrice())).outcome())
                .isEqualTo(Outcome.ALREADY_PROCESSED);

        assertThat(promotionRepository.findById(promo.getId()).orElseThrow().getUsedCount()).isEqualTo(1);
        assertThat(paymentRepository.findByBookingIdOrderByCreatedAtDesc(held.id())).hasSize(1);
    }

    @Test
    @DisplayName("Số tiền khác số tiền đơn: INVALID_AMOUNT, không đổi gì")
    void settleRejectsWrongAmount() {
        BookingResponse held = hold(null);
        bookingService.createPendingPayment(held.id(), new InternalPendingPaymentRequest("VNPAY", "REF_1"));

        var result = bookingService.settleGatewayPayment(success("REF_1", new BigDecimal("1000")));

        assertThat(result.outcome()).isEqualTo(Outcome.INVALID_AMOUNT);
        assertThat(bookingRepository.findById(held.id()).orElseThrow().getStatus()).isEqualTo(BookingStatus.PENDING);
        assertThat(paymentRepository.findByPaymentGatewayAndTransactionNo(PaymentGateway.VNPAY, "REF_1")
                .orElseThrow().getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(seatStatusOf(held)).containsOnly(SeatStatus.HOLDING);
    }

    @Test
    @DisplayName("Giao dịch thất bại: ghi FAILED, đơn vẫn PENDING và thanh toán lại được")
    void settleFailureKeepsBookingPending() {
        BookingResponse held = hold(null);
        bookingService.createPendingPayment(held.id(), new InternalPendingPaymentRequest("VNPAY", "REF_1"));

        var result = bookingService.settleGatewayPayment(new InternalSettlePaymentRequest(
                "VNPAY", "REF_1", false, held.totalPrice(), "NCB", "24", null, null));

        assertThat(result.outcome()).isEqualTo(Outcome.FAILED_RECORDED);
        assertThat(bookingRepository.findById(held.id()).orElseThrow().getStatus()).isEqualTo(BookingStatus.PENDING);
        assertThat(seatStatusOf(held)).containsOnly(SeatStatus.HOLDING);

        bookingService.createPendingPayment(held.id(), new InternalPendingPaymentRequest("VNPAY", "REF_2"));
        assertThat(bookingService.settleGatewayPayment(success("REF_2", held.totalPrice())).outcome())
                .isEqualTo(Outcome.CONFIRMED);
    }

    @Test
    @DisplayName("Mã tham chiếu không tồn tại -> 404 (IPN trả 01)")
    void settleUnknownTransaction() {
        assertThatThrownBy(() -> bookingService.settleGatewayPayment(success("NOPE_1", new BigDecimal("1"))))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("Tiền về sau khi đơn hết hạn: NEEDS_REFUND, giao dịch không tính SUCCESS, đơn không PAID")
    void settleAfterExpiryNeedsRefund() {
        BookingResponse held = hold(null);
        bookingService.createPendingPayment(held.id(), new InternalPendingPaymentRequest("VNPAY", "REF_1"));
        Booking booking = bookingRepository.findById(held.id()).orElseThrow();
        booking.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        bookingRepository.saveAndFlush(booking);

        var result = bookingService.settleGatewayPayment(success("REF_1", held.totalPrice()));

        assertThat(result.outcome()).isEqualTo(Outcome.NEEDS_REFUND);
        assertThat(bookingRepository.findById(held.id()).orElseThrow().getStatus()).isNotEqualTo(BookingStatus.PAID);
        Payment payment = paymentRepository.findByPaymentGatewayAndTransactionNo(PaymentGateway.VNPAY, "REF_1")
                .orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(payment.getResponseCode()).isEqualTo(BookingService.NEED_REFUND_RESPONSE_CODE);
    }

    // ------------------------------------------------------------------ helpers

    private InternalSettlePaymentRequest success(String txnRef, BigDecimal amount) {
        return new InternalSettlePaymentRequest("VNPAY", txnRef, true, amount, "NCB", "00", "14000001",
                LocalDateTime.of(2026, 12, 9, 10, 3, 15));
    }

    private BookingResponse hold(String promotionCode) {
        List<TripSeat> seats = tripSeatRepository.findByTripIdOrderByFloorAscSeatNameAsc(trip.getId());
        return bookingService.holdSeats(USER, new HoldSeatsRequest(trip.getId(), List.of(seats.get(0).getId()),
                null, null, "Nguyễn Văn A", "0901234567", "a@example.com", promotionCode));
    }

    private List<SeatStatus> seatStatusOf(BookingResponse held) {
        return bookingDetailRepository.findByBookingIdWithSeat(held.id()).stream()
                .map(detail -> detail.getSeat().getStatus())
                .toList();
    }

    private Promotion promotion(String code) {
        LocalDateTime now = LocalDateTime.now();
        Promotion p = new Promotion();
        p.setCode(code);
        p.setTitle("Giảm 50k");
        p.setDiscountType(DiscountType.FIXED);
        p.setDiscountValue(new BigDecimal("50000"));
        p.setMinOrderValue(BigDecimal.ZERO);
        p.setStartsAt(now.minusDays(1));
        p.setEndsAt(now.plusDays(30));
        p.setUsageLimit(10);
        p.setUsedCount(0);
        p.setFeatured(false);
        p.setActive(true);
        return promotionRepository.saveAndFlush(p);
    }

    private Location location(String name, String slug) {
        Location location = new Location();
        location.setName(name);
        location.setSlug(slug);
        return location;
    }
}
