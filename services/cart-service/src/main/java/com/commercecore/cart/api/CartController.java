package com.commercecore.cart.api;

import java.net.URI;
import java.util.Map;
import java.util.UUID;

import com.commercecore.cart.application.AddCartItemCommand;
import com.commercecore.cart.application.AddCartItemService;
import com.commercecore.cart.application.CreateCartService;
import com.commercecore.cart.application.GetCartService;
import com.commercecore.cart.application.InvalidCartInputException;
import com.commercecore.cart.application.RemoveCartItemService;
import com.commercecore.cart.application.UpdateCartItemQuantityCommand;
import com.commercecore.cart.application.UpdateCartItemQuantityService;
import com.commercecore.cart.infrastructure.persistence.Cart;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/carts")
public class CartController {

    private final CreateCartService createCartService;
    private final GetCartService getCartService;
    private final AddCartItemService addCartItemService;
    private final UpdateCartItemQuantityService updateCartItemQuantityService;
    private final RemoveCartItemService removeCartItemService;

    public CartController(CreateCartService createCartService, GetCartService getCartService,
                          AddCartItemService addCartItemService,
                          UpdateCartItemQuantityService updateCartItemQuantityService,
                          RemoveCartItemService removeCartItemService) {
        this.createCartService = createCartService;
        this.getCartService = getCartService;
        this.addCartItemService = addCartItemService;
        this.updateCartItemQuantityService = updateCartItemQuantityService;
        this.removeCartItemService = removeCartItemService;
    }

    @PostMapping
    public ResponseEntity<CartResponse> create(@AuthenticationPrincipal Jwt jwt,
            @RequestBody(required = false) Map<String, Object> request) {
        if (request != null && !request.isEmpty()) {
            throw new InvalidCartInputException("Cart creation accepts no ownership fields");
        }
        Cart cart = createCartService.create(UUID.fromString(jwt.getSubject()));
        return ResponseEntity.created(URI.create("/api/v1/carts/" + cart.getId())).body(toResponse(cart));
    }

    @GetMapping("/{cartId}")
    public CartResponse get(@PathVariable("cartId") UUID cartId, @AuthenticationPrincipal Jwt jwt) {
        return toResponse(getCartService.getForCustomer(cartId, UUID.fromString(jwt.getSubject())));
    }

    @PostMapping("/{cartId}/items")
    public CartResponse addItem(@PathVariable("cartId") UUID cartId,
            @Valid @RequestBody AddCartItemRequest request, @AuthenticationPrincipal Jwt jwt) {
        AddCartItemCommand command = new AddCartItemCommand(cartId, request.productId(), request.quantity());
        return toResponse(addCartItemService.add(command, UUID.fromString(jwt.getSubject())));
    }

    @PutMapping("/{cartId}/items/{productId}")
    public CartResponse updateQuantity(@PathVariable("cartId") UUID cartId,
                                       @PathVariable("productId") UUID productId,
                                       @Valid @RequestBody UpdateCartItemQuantityRequest request,
                                       @AuthenticationPrincipal Jwt jwt) {
        return toResponse(updateCartItemQuantityService.update(
                new UpdateCartItemQuantityCommand(cartId, productId, request.quantity()), UUID.fromString(jwt.getSubject())));
    }

    @DeleteMapping("/{cartId}/items/{productId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeItem(@PathVariable("cartId") UUID cartId, @PathVariable("productId") UUID productId,
            @AuthenticationPrincipal Jwt jwt) {
        removeCartItemService.remove(cartId, productId, UUID.fromString(jwt.getSubject()));
    }

    private CartResponse toResponse(Cart cart) {
        return new CartResponse(cart.getId(), cart.getItems().stream()
                .map(item -> new CartItemResponse(item.getProductId(), item.getQuantity(), item.getRevision())).toList(),
                cart.getCreatedAt(), cart.getUpdatedAt());
    }
}
