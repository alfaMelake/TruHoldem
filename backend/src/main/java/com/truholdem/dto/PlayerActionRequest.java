package com.truholdem.dto;

import com.truholdem.model.PlayerAction;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;


public class PlayerActionRequest {

    @NotBlank(message = "Player ID is required")
    private String playerId;

    @NotNull(message = "Action is required")
    private PlayerAction action;

    @Min(value = 0, message = "Amount cannot be negative")
    private int amount;

    /**
     * The client's id for this action. The same id sent again is the same action retried
     * (a double click, a resent request) and is not applied twice. Optional.
     */
    @Size(max = 64, message = "Action id is at most 64 characters")
    private String actionId;

    /**
     * The table's action sequence as the client saw it when the action was chosen. If the
     * table has moved on since, the action is refused rather than applied to a decision it
     * was not meant for. Optional.
     */
    private Integer expectedSequence;

    public PlayerActionRequest() {
    }

    public PlayerActionRequest(String playerId, PlayerAction action, int amount) {
        this.playerId = playerId;
        this.action = action;
        this.amount = amount;
    }

    
    public String getPlayerId() {
        return playerId;
    }

    public void setPlayerId(String playerId) {
        this.playerId = playerId;
    }

    public PlayerAction getAction() {
        return action;
    }

    public void setAction(PlayerAction action) {
        this.action = action;
    }

    public int getAmount() {
        return amount;
    }

    public void setAmount(int amount) {
        this.amount = amount;
    }

    public String getActionId() {
        return actionId;
    }

    public void setActionId(String actionId) {
        this.actionId = actionId;
    }

    public Integer getExpectedSequence() {
        return expectedSequence;
    }

    public void setExpectedSequence(Integer expectedSequence) {
        this.expectedSequence = expectedSequence;
    }

    @Override
    public String toString() {
        return "PlayerActionRequest{" +
                "playerId='" + playerId + '\'' +
                ", action=" + action +
                ", amount=" + amount +
                '}';
    }
}
