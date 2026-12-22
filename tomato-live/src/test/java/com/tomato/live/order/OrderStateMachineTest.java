package com.tomato.live.order;

import com.tomato.live.common.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderStateMachineTest {

    @Test
    void allowsHappyPathTransitions() {
        assertThatCode(() -> OrderStateMachine.assertCanTransition(OrderStatus.PLACED, OrderStatus.ACCEPTED))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.assertCanTransition(OrderStatus.ACCEPTED, OrderStatus.READY))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.assertCanTransition(OrderStatus.READY, OrderStatus.PICKED_UP))
                .doesNotThrowAnyException();
        assertThatCode(() -> OrderStateMachine.assertCanTransition(OrderStatus.PICKED_UP, OrderStatus.DELIVERED))
                .doesNotThrowAnyException();
    }

    @Test
    void allowsValidCancellations() {
        assertThat(OrderStateMachine.canTransition(OrderStatus.PLACED, OrderStatus.CANCELLED)).isTrue();
        assertThat(OrderStateMachine.canTransition(OrderStatus.ACCEPTED, OrderStatus.CANCELLED)).isTrue();
        assertThat(OrderStateMachine.canTransition(OrderStatus.READY, OrderStatus.CANCELLED)).isTrue();
        assertThat(OrderStateMachine.canTransition(OrderStatus.PICKED_UP, OrderStatus.CANCELLED)).isFalse();
        assertThat(OrderStateMachine.canTransition(OrderStatus.DELIVERED, OrderStatus.CANCELLED)).isFalse();
    }

    @Test
    void rejectsSkippedOrBackwardTransitions() {
        assertThatThrownBy(() -> OrderStateMachine.assertCanTransition(OrderStatus.PLACED, OrderStatus.READY))
                .isInstanceOf(ApiException.class)
                .extracting("status", "code")
                .containsExactly(HttpStatus.CONFLICT, "ILLEGAL_STATE_TRANSITION");

        assertThat(OrderStateMachine.canTransition(OrderStatus.PLACED, OrderStatus.DELIVERED)).isFalse();
        assertThat(OrderStateMachine.canTransition(OrderStatus.DELIVERED, OrderStatus.PICKED_UP)).isFalse();
        assertThat(OrderStateMachine.canTransition(OrderStatus.CANCELLED, OrderStatus.ACCEPTED)).isFalse();
        assertThat(OrderStateMachine.canTransition(OrderStatus.READY, OrderStatus.ACCEPTED)).isFalse();
    }
}
