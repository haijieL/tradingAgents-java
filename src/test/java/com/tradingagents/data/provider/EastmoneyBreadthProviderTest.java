package com.tradingagents.data.provider;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EastmoneyBreadthProviderTest {

    @Test
    void aggregatesBucketsWithCnBoundaries() {
        // 分档边界与 CN get_daily_stats 一致：>=5 / [3,5) / <=-5 / (-5,-3]
        List<Double> page1 = List.of(6.0, 5.0, 4.0, 3.0, -3.0, -5.0, -6.0, 0.0);
        EastmoneyBreadthProvider provider = new EastmoneyBreadthProvider() {
            @Override
            PageResult fetchPage(int pn) {
                return pn == 1
                        ? new PageResult(8, page1)
                        : new PageResult(8, List.of());
            }
        };
        EastmoneyBreadthProvider.BreadthStats stats = provider.snapshotDistribution();
        assertThat(stats).isNotNull();
        assertThat(stats.up()).isEqualTo(4);
        assertThat(stats.down()).isEqualTo(3);
        assertThat(stats.flat()).isEqualTo(1);
        assertThat(stats.total()).isEqualTo(8);
        assertThat(stats.upGte5()).isEqualTo(2);
        assertThat(stats.up3to5()).isEqualTo(2);
        assertThat(stats.downLteMinus5()).isEqualTo(2);
        assertThat(stats.down3to5()).isEqualTo(1);
    }

    @Test
    void pagesUntilTotalCovered() {
        EastmoneyBreadthProvider provider = new EastmoneyBreadthProvider() {
            @Override
            PageResult fetchPage(int pn) {
                return pn <= 3 ? new PageResult(300, List.of(1.0, 2.0)) : new PageResult(300, List.of());
            }
        };
        EastmoneyBreadthProvider.BreadthStats stats = provider.snapshotDistribution();
        assertThat(stats.total()).isEqualTo(6);
    }

    @Test
    void nullPageOrEmptyFirstPageYieldsNullStats() {
        EastmoneyBreadthProvider failing = new EastmoneyBreadthProvider() {
            @Override
            PageResult fetchPage(int pn) {
                return null;
            }
        };
        assertThat(failing.snapshotDistribution()).isNull();

        EastmoneyBreadthProvider empty = new EastmoneyBreadthProvider() {
            @Override
            PageResult fetchPage(int pn) {
                return new PageResult(0, List.of());
            }
        };
        assertThat(empty.snapshotDistribution()).isNull();
    }
}
